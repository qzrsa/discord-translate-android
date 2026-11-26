package io.github.qzrsa.dctranslate.core;

import android.os.Handler;
import android.os.Looper;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 翻译任务调度：去重、限流、可中断、指数退避重试，结果回主线程。
 */
public final class Scheduler {

    public interface Engine {
        String translate(String text) throws Exception;

        default void cancel(Thread thread) {
            Http.cancelRequestOn(thread);
        }
    }

    public interface Acceptance {
        boolean isStillValid(int generation, String contentHash);
    }

    public interface Callback {
        void onResult(String key, boolean stillValid, String translation, Throwable error);
    }

    private static final int MAX_ATTEMPTS = 3;
    private static final int POOL_MAX = 8;

    private static volatile Scheduler instance;

    private final ThreadPoolExecutor pool = new ThreadPoolExecutor(
            0, POOL_MAX, 30, TimeUnit.SECONDS, new SynchronousQueue<>(),
            r -> {
                Thread t = new Thread(r, "dc-translate");
                t.setDaemon(true);
                return t;
            },
            new ThreadPoolExecutor.AbortPolicy());

    private final AdjustableSemaphore permits = new AdjustableSemaphore(Config.DEF_CONCURRENCY);
    private final Object concurrencyLock = new Object();
    private final AtomicInteger configured = new AtomicInteger(Config.DEF_CONCURRENCY);
    private final Set<String> inFlight = ConcurrentHashMap.newKeySet();
    private volatile boolean shutdown;

    private final AtomicInteger completed = new AtomicInteger();
    private final AtomicInteger failed = new AtomicInteger();
    private final AtomicInteger discarded = new AtomicInteger();

    private Scheduler() {
    }

    public static Scheduler get() {
        Scheduler s = instance;
        if (s != null) return s;
        synchronized (Scheduler.class) {
            if (instance == null) instance = new Scheduler();
            return instance;
        }
    }

    public static void reset() {
        synchronized (Scheduler.class) {
            if (instance != null) {
                instance.shutdownNow();
                instance = null;
            }
        }
    }

    public void shutdownNow() {
        shutdown = true;
        try {
            pool.shutdownNow();
        } catch (Throwable ignored) {
        }
        inFlight.clear();
    }

    public void setMaxConcurrency(int value) {
        int target = Math.max(1, Math.min(POOL_MAX, value));
        synchronized (concurrencyLock) {
            int current = configured.get();
            if (target == current) return;
            configured.set(target);
            if (target > current) {
                permits.release(target - current);
            } else {
                permits.reduce(current - target);
            }
        }
    }

    public String stats() {
        return "completed=" + completed.get() + " failed=" + failed.get() + " discarded=" + discarded.get()
                + " inFlight=" + inFlight.size() + " concurrency=" + configured.get();
    }

    private static void post(Runnable r) {
        MainThread.post(r);
    }

    public void submit(String key, String contentHash, String text, Engine engine,
                       Acceptance acceptance, Callback callback) {
        int generation = StateStore.get().generation();
        final String taskKey = key + "|" + contentHash + "|" + generation;
        if (shutdown || !inFlight.add(taskKey)) return;
        try {
            pool.execute(() -> runTask(taskKey, key, contentHash, generation, text, engine, acceptance, callback));
        } catch (Throwable t) {
            inFlight.remove(taskKey);
            post(() -> callback.onResult(key, false, null,
                    new TranslationException(TranslationException.Kind.UNKNOWN, "线程池已满")));
        }
    }

    private void runTask(String taskKey, String key, String contentHash, int generation, String text,
                         Engine engine, Acceptance acceptance, Callback callback) {
        Thread worker = Thread.currentThread();
        String result = null;
        Throwable error = null;
        try {
            result = translateWithRetry(generation, contentHash, text, engine, acceptance, worker);
        } catch (Throwable t) {
            error = t;
        } finally {
            inFlight.remove(taskKey);
        }
        if (shutdown) return;
        final String outText = result;
        final Throwable outError = error;
        post(() -> {
            if (shutdown) return;
            boolean valid = false;
            try {
                valid = acceptance.isStillValid(generation, contentHash);
            } catch (Throwable ignored) {
            }
            if (valid) {
                if (outError == null) completed.incrementAndGet();
                else failed.incrementAndGet();
            } else {
                discarded.incrementAndGet();
            }
            callback.onResult(key, valid, outText, outError);
        });
    }

    private String translateWithRetry(int generation, String contentHash, String text,
                                      Engine engine, Acceptance acceptance, Thread worker) throws Throwable {
        Throwable last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            if (shutdown || worker.isInterrupted()) {
                throw new TranslationException(TranslationException.Kind.CANCELLED, "任务已取消");
            }
            boolean acquired = false;
            try {
                permits.acquire();
                acquired = true;
                if (shutdown || worker.isInterrupted()) {
                    throw new TranslationException(TranslationException.Kind.CANCELLED, "任务已取消");
                }
                if (!acceptance.isStillValid(generation, contentHash)) {
                    throw new TranslationException(TranslationException.Kind.CANCELLED, "任务已失效");
                }
                String out = engine.translate(text);
                release();
                acquired = false;
                return out;
            } catch (InterruptedException e) {
                worker.interrupt();
                throw new TranslationException(TranslationException.Kind.CANCELLED, "任务已取消", e);
            } catch (Throwable t) {
                last = t;
                if (!(t instanceof TranslationException) || !((TranslationException) t).isRetryable()
                        || attempt == MAX_ATTEMPTS) {
                    throw t;
                }
                long delay = backoffMillis(attempt, t);
                if (shutdown || !sleep(delay)) {
                    throw new TranslationException(TranslationException.Kind.CANCELLED, "重试等待被中断", t);
                }
            } finally {
                if (acquired) release();
            }
        }
        throw last != null ? last : new TranslationException(TranslationException.Kind.UNKNOWN, "未知失败");
    }

    private void release() {
        synchronized (concurrencyLock) {
            permits.release();
        }
    }

    static long backoffMillis(int attempt, Throwable t) {
        long base = 1000L * (1L << (attempt - 1));
        long capped = Math.min(4000L, base);
        if (t instanceof TranslationException) {
            TranslationException te = (TranslationException) t;
            if (te.httpStatus() == 429) {
                return Math.min(60000L, Math.max(te.retryAfterSeconds() * 1000L, Math.min(8000L, base * 2)));
            }
        }
        return capped;
    }

    private static boolean sleep(long ms) {
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public static String contentHash(String text, String version) {
        String hex = Sha256.digestHex(text, version);
        return hex != null ? hex : Integer.toHexString((text + "|" + version).hashCode());
    }

    /** 可动态调整许可数的信号量。 */
    private static final class AdjustableSemaphore extends Semaphore {
        AdjustableSemaphore(int permits) {
            super(permits, true);
        }

        void reduce(int n) {
            reducePermits(n);
        }
    }

    /** 主线程投递（模块安装后可用；未安装时直接丢弃，避免误在后台线程动 UI）。 */
    public static final class MainThread {
        private static volatile Handler handler;
        private static volatile long epoch;

        private MainThread() {
        }

        public static void install() {
            synchronized (MainThread.class) {
                if (handler == null) handler = new Handler(Looper.getMainLooper());
                epoch++;
            }
        }

        public static void clear() {
            Handler h;
            synchronized (MainThread.class) {
                h = handler;
                handler = null;
                epoch++;
            }
            if (h != null) h.removeCallbacksAndMessages(null);
        }

        public static void post(Runnable r) {
            Handler h;
            long at;
            synchronized (MainThread.class) {
                h = handler;
                at = epoch;
            }
            if (h == null) return;
            Runnable guarded = () -> {
                synchronized (MainThread.class) {
                    if (at != epoch) return;
                }
                r.run();
            };
            if (Looper.myLooper() == Looper.getMainLooper()) guarded.run();
            else h.post(guarded);
        }
    }
}
