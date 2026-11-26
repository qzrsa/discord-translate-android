package io.github.qzrsa.dctranslate.hooks;

import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.View;
import android.widget.TextView;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.qzrsa.dctranslate.core.Config;
import io.github.qzrsa.dctranslate.core.EnglishDetector;
import io.github.qzrsa.dctranslate.core.Scheduler;
import io.github.qzrsa.dctranslate.core.TranslationCache;
import io.github.qzrsa.dctranslate.core.TranslationException;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 基于 MessageContentView.setText 的渲染钩子。
 *
 * <p>Discord 356.x 起对内部方法名做了 R8 混淆（setMessageContent 变成 d、configureReply 变成 p），
 * 按名字反射无法再绑定。但 setText 是 TextView 的重写方法，名字不可能被改，
 * 所以在这里拿到已经渲染好的富文本，翻译后追加在原文下方。
 */
public final class TextRenderHook {

    private static final String TAG = "DCTranslate";
    /** 渲染链路诊断日志，排查时临时打开。 */
    private static final boolean DEBUG = false;
    /** 按类名识别自己插入的标记：热重载换了 ClassLoader，按类型比较会失效。 */
    private static final String SPAN_CLASS_NAME = TranslationSpan.class.getName();

    private static final String CLS_MESSAGE_CONTENT_VIEW =
            "com.discord.chat.presentation.message.view.MessageContentView";

    private static volatile Method setTextMethod;

    /** 防止自己回写时再次触发钩子。 */
    private static final ThreadLocal<Boolean> REENTER = new ThreadLocal<Boolean>() {
        @Override
        protected Boolean initialValue() {
            return Boolean.FALSE;
        }
    };

    /** 译文缓存，带上限避免长会话无限增长。 */
    private static final BoundedMap<String, String> TRANSLATED = new BoundedMap<>(3000);
    /** 失败记录（含冷却截止时间），过冷却期会重新尝试。 */
    private static final BoundedMap<String, FailInfo> FAILED = new BoundedMap<>(1500);
    private static final Set<String> INFLIGHT = ConcurrentHashMap.newKeySet();
    private static final Map<String, List<WeakReference<View>>> VIEWS = new ConcurrentHashMap<>();
    private static final java.util.concurrent.ConcurrentLinkedQueue<String> VIEW_ORDER =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static final int MAX_VIEW_KEYS = 800;

    /** 默认值；实际取用户配置（设置页可拖动/手填）。 */
    private static final int FALLBACK_MAX_CHARS = 4000;
    private static final int FALLBACK_SKIP_CHARS = 8000;

    /** 失败冷却：可重试的错误短冷却，配置/鉴权类错误长冷却。 */
    private static final long COOL_TRANSIENT_MS = 20_000L;
    private static final long COOL_PERMANENT_MS = 10 * 60_000L;

    private static final class FailInfo {
        final long until;
        final String message;

        FailInfo(long until, String message) {
            this.until = until;
            this.message = message;
        }
    }

    /** 带容量上限的 LRU，用来存译文与失败记录。 */
    private static final class BoundedMap<K, V> {
        private final int limit;
        private final java.util.LinkedHashMap<K, V> map;

        BoundedMap(int limit) {
            this.limit = limit;
            this.map = new java.util.LinkedHashMap<K, V>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                    return size() > BoundedMap.this.limit;
                }
            };
        }

        synchronized V get(K key) {
            return map.get(key);
        }

        synchronized void put(K key, V value) {
            map.put(key, value);
        }

        synchronized void remove(K key) {
            map.remove(key);
        }

        synchronized boolean contains(K key) {
            return map.containsKey(key);
        }

        synchronized java.util.List<K> keys() {
            return new ArrayList<>(map.keySet());
        }

        synchronized void clear() {
            map.clear();
        }
    }

    private TextRenderHook() {
    }

    public static List<XposedInterface.HookHandle> install(XposedModule module, ClassLoader cl) {
        List<XposedInterface.HookHandle> handles = new ArrayList<>(1);
        Class<?> viewClass;
        try {
            viewClass = Class.forName(CLS_MESSAGE_CONTENT_VIEW, false, cl);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "找不到 MessageContentView: " + t);
            return handles;
        }
        android.util.Log.i(TAG, "MessageContentView 父类 = "
                + (viewClass.getSuperclass() == null ? "?" : viewClass.getSuperclass().getName()));

        Method target = null;
        for (Method m : viewClass.getDeclaredMethods()) {
            if (!"setText".equals(m.getName())) continue;
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length == 2 && CharSequence.class.isAssignableFrom(ps[0])) {
                target = m;
                break;
            }
        }
        if (target == null) {
            android.util.Log.w(TAG, "MessageContentView 里没有可用的 setText(CharSequence, BufferType)");
            return handles;
        }
        target.setAccessible(true);
        setTextMethod = target;
        final Method setText = target;
        android.util.Log.i(TAG, "已定位 setText: " + setText.getDeclaringClass().getName()
                + "#setText(" + setText.getParameterTypes()[0].getName() + ", "
                + setText.getParameterTypes()[1].getName() + ")");

        handles.add(module.hook(setText)
                .setId("dct.setText")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object result = chain.proceed();
                    if (Boolean.TRUE.equals(REENTER.get())) return result;
                    try {
                        Object self = chain.getThisObject();
                        Object arg = chain.getArg(0);
                        if (self instanceof View && arg instanceof CharSequence) {
                            onRendered((View) self, (CharSequence) arg);
                        }
                    } catch (Throwable ignored) {
                    }
                    return result;
                }));
        return handles;
    }

    // ---------------- 渲染入口 ----------------

    private static void onRendered(View view, CharSequence text) {
        Config.Snapshot cfg = HookBridge.get().config();
        if (!cfg.enabled) return;
        if (text instanceof Spanned && cutOf((Spanned) text) >= 0) return;
        String plain = normalize(text.toString());
        if (plain.isEmpty()) return;
        int skipChars = cfg.skipChars > 0 ? cfg.skipChars : FALLBACK_SKIP_CHARS;
        int maxChars = cfg.maxChars > 0 ? cfg.maxChars : FALLBACK_MAX_CHARS;
        if (plain.length() > skipChars) {
            if (DEBUG) android.util.Log.i(TAG, "  -> 跳过：超过 " + skipChars + " 字");
            return;
        }
        if (DEBUG) android.util.Log.i(TAG, "render len=" + plain.length() + " 「" + preview(plain) + "」");

        String key = "t:" + Scheduler.contentHash(plain, cfg.version());
        remember(key, view);

        String cached = TRANSLATED.get(key);
        if (cached != null) {
            if (DEBUG) android.util.Log.i(TAG, "  -> 内存命中");
            apply(key, view, text, cached);
            return;
        }
        String remembered = TranslationCache.get().get(key);
        if (remembered != null) {
            if (DEBUG) android.util.Log.i(TAG, "  -> 缓存命中");
            TRANSLATED.put(key, remembered);
            apply(key, view, text, remembered);
            return;
        }

        FailInfo failed = FAILED.get(key);
        if (failed != null) {
            if (System.currentTimeMillis() < failed.until) {
                // 还在冷却期：保持原文，不要再打接口
                return;
            }
            FAILED.remove(key);
        }
        if (!cfg.isUsable()) {
            warnOnce("接口地址或模型未填写，跳过翻译");
            return;
        }

        EnglishDetector.Verdict verdict = EnglishDetector.evaluate(plain, 1, 0, isCodeHeavy(plain));
        if (!verdict.shouldTranslate) {
            if (DEBUG) android.util.Log.i(TAG, "  -> 跳过：" + verdict.reason);
            return;
        }

        if (!INFLIGHT.add(key)) {
            if (DEBUG) android.util.Log.i(TAG, "  -> 已在请求中");
            return;
        }
        apply(key, view, text, null);

        final boolean truncated = plain.length() > maxChars;
        final String payload = truncated ? plain.substring(0, maxChars) : plain;

        Scheduler.get().submit(key, key, payload, HookBridge.get().engine(),
                (generation, contentHash) -> HookBridge.get().config().enabled,
                (k, valid, translation, error) -> {
                    INFLIGHT.remove(k);
                    if (translation != null && !translation.isEmpty()) {
                        String out = truncated
                                ? translation + "\n…（原文 " + plain.length() + " 字，仅译前 "
                                        + maxChars + " 字）"
                                : translation;
                        TRANSLATED.put(k, out);
                        TranslationCache.get().put(k, out);
                    } else {
                        long cool = hardError(error) ? COOL_PERMANENT_MS : COOL_TRANSIENT_MS;
                        FAILED.put(k, new FailInfo(System.currentTimeMillis() + cool, describe(error)));
                        android.util.Log.w(TAG, "翻译失败（" + (cool / 1000) + "s 后重试）: " + describe(error));
                        // 网络抖动这类错误，屏幕上那条消息不会再触发 setText，
                        // 冷却结束后主动扫一遍，否则会一直停在没有译文的状态。
                        if (cool == COOL_TRANSIENT_MS) scheduleRetrySweep(cool + 1500L);
                    }
                    if (DEBUG) android.util.Log.i(TAG, "回调 key=" + k.substring(0, 6)
                            + " 译文=" + (translation != null) + " 错误=" + describe(error));
                    refresh(k);
                });
    }

    /** 配置错、鉴权失败这类重试也没用的错误。 */
    private static boolean hardError(Throwable error) {
        if (!(error instanceof TranslationException)) return false;
        TranslationException te = (TranslationException) error;
        if (te.kind() == TranslationException.Kind.CONFIG) return true;
        int status = te.httpStatus();
        return status >= 400 && status < 500 && status != 429;
    }

    /** 把译文追加到原文下方。translation 为 null 表示「翻译中」。 */
    private static void apply(String key, View view, CharSequence original, String translation) {
        try {
            if (DEBUG) android.util.Log.i(TAG, "apply " + (translation == null ? "占位" : "译文")
                    + " view=" + Integer.toHexString(System.identityHashCode(view)));
            Config.Snapshot cfg = HookBridge.get().config();
            SpannableStringBuilder sb = new SpannableStringBuilder(original);
            sb.append('\n');
            int start = sb.length();
            String prefix = prefixOf(cfg);
            sb.append(prefix).append(translation != null ? translation : "翻译中…");
            int end = sb.length();
            sb.setSpan(new ForegroundColorSpan(translation != null ? 0xFF7B83F5 : 0xFF8A8F9C),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new RelativeSizeSpan(0.96f), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new TranslationSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            writeBack(view, sb);
            // Discord 偶尔会在写入后立刻自己重排一次，把新高度算回旧值，
            // 表现为"文本里有译文、屏幕上却只显示原文"。隔一帧再校一次。
            if (translation != null) repaintLater(view, sb);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "apply 失败: " + t);
        }
    }

    /** 行尾标记样式：胶囊 = 译 · / 简洁 = 竖线 / 关闭 = 无前缀。 */
    private static String prefixOf(Config.Snapshot cfg) {
        if (cfg.prefix != null && !cfg.prefix.isEmpty()) return cfg.prefix;
        if (Config.CHIP_ICON.equals(cfg.chipStyle)) return "┃ ";
        if (Config.CHIP_OFF.equals(cfg.chipStyle)) return "";
        return "译 · ";
    }

    private static void writeBack(final View view, final CharSequence text) {
        if (setTextMethod == null) {
            android.util.Log.w(TAG, "回写失败：setTextMethod 为空");
            return;
        }
        Method m = setTextMethod;
        REENTER.set(Boolean.TRUE);
        try {
            m.invoke(view, text, bufferType(m));
            view.requestLayout();
            view.invalidate();
            if (DEBUG) android.util.Log.i(TAG, "  回写成功 len=" + text.length());
        } catch (Throwable t) {
            android.util.Log.w(TAG, "回写失败: " + t);
        } finally {
            REENTER.set(Boolean.FALSE);
        }
    }

    private static Object bufferType(Method setText) {
        try {
            Class<?> bt = setText.getParameterTypes()[1];
            Object[] values = bt.getEnumConstants();
            if (values != null) {
                for (Object v : values) {
                    if ("SPANNABLE".equals(String.valueOf(v))) return v;
                }
                if (values.length > 0) return values[0];
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void refresh(final String key) {
        List<WeakReference<View>> refs = VIEWS.get(key);
        if (DEBUG) android.util.Log.i(TAG, "refresh " + key.substring(0, 6) + " refs=" + (refs == null ? -1 : refs.size()));
        if (refs == null || refs.isEmpty()) return;
        Scheduler.MainThread.post(() -> {
            String translation = TRANSLATED.get(key);
            Config.Snapshot cfg = HookBridge.get().config();
            String version = cfg == null ? "" : cfg.version();
            for (WeakReference<View> ref : refs) {
                View v = ref.get();
                if (v == null) continue;
                try {
                    CharSequence current = v instanceof TextView ? ((TextView) v).getText() : null;
                    if (current == null) continue;
                    CharSequence base = current;
                    int cut = current instanceof Spanned ? cutOf((Spanned) current) : -1;
                    if (cut >= 0) base = ((Spanned) current).subSequence(0, cut);
                    // Discord 常在"占位"和"译文"之间把这一行重新渲染成纯文本，
                    // 这时拿不到标记 span，但仍然可以把译文补上去，不能直接放弃。
                    // 反过来，RecyclerView 会把滚出屏幕的行复用给别的消息，
                    // 所以先确认这个 View 现在显示的确实还是同一条消息。
                    if (!key.equals("t:" + Scheduler.contentHash(normalize(base.toString()), version))) {
                        if (DEBUG) android.util.Log.i(TAG, "  -> 视图已被复用，不回写旧译文");
                        continue;
                    }
                    if (translation != null) {
                        apply(key, v, base, translation);
                    } else if (cut >= 0) {
                        // 失败或无效：把之前占位的「翻译中…」摘掉，别让用户干等
                        writeBack(v, base);
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** 去掉我们追加的译文尾巴，只保留原始渲染文本。 */
    /** 我们追加的译文从哪儿开始；-1 表示这段文本里没有我们的标记。 */
    private static int cutOf(Spanned sp) {
        int cut = -1;
        Object[] all = sp.getSpans(0, sp.length(), Object.class);
        if (all == null) return -1;
        for (Object s : all) {
            if (s == null || !SPAN_CLASS_NAME.equals(s.getClass().getName())) continue;
            int start = sp.getSpanStart(s);
            if (start >= 0 && (cut < 0 || start < cut)) cut = start;
        }
        if (cut < 0) return -1;
        if (cut > 0 && sp.charAt(cut - 1) == '\n') cut--;
        return Math.max(0, cut);
    }

    private static CharSequence stripMarks(Spanned sp) {
        int cut = cutOf(sp);
        return cut < 0 ? null : sp.subSequence(0, cut);
    }

    private static void remember(String key, View view) {
        List<WeakReference<View>> refs = VIEWS.get(key);
        if (refs == null) {
            refs = new CopyOnWriteArrayList<>();
            List<WeakReference<View>> prev = VIEWS.putIfAbsent(key, refs);
            if (prev != null) {
                refs = prev;
            } else {
                VIEW_ORDER.add(key);
                trimViews();
            }
        }
        for (WeakReference<View> ref : refs) {
            if (ref.get() == view) return;
        }
        refs.add(new WeakReference<>(view));
        if (refs.size() > 60) refs.remove(0);
    }

    /** 视图表按 key 数量兜底，防止长时间刷屏后无限增长。 */
    private static void trimViews() {
        while (VIEW_ORDER.size() > MAX_VIEW_KEYS) {
            String oldest = VIEW_ORDER.poll();
            if (oldest == null) break;
            VIEWS.remove(oldest);
        }
    }

    private static final java.util.concurrent.atomic.AtomicBoolean RETRY_PENDING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /** 失败冷却结束后自动补扫一次，最多同时挂一个。 */
    private static void scheduleRetrySweep(long delayMs) {
        if (!RETRY_PENDING.compareAndSet(false, true)) return;
        Runnable task = () -> {
            RETRY_PENDING.set(false);
            retranslateVisible();
        };
        try {
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(task, delayMs);
        } catch (Throwable t) {
            RETRY_PENDING.set(false);
        }
    }

    private static void repaintLater(final View view, final CharSequence expected) {
        try {
            for (long delay : new long[]{320L, 1200L}) {
                view.postDelayed(() -> {
                    try {
                        CharSequence cur = view instanceof TextView ? ((TextView) view).getText() : null;
                        if (cur == null || !cur.toString().contentEquals(expected)) return;
                        writeBack(view, expected);
                    } catch (Throwable ignored) {
                    }
                }, delay);
            }
        } catch (Throwable ignored) {
        }
    }

    private static String normalize(String s) {
        return s.replace('\u00A0', ' ').trim();
    }

    private static String preview(String s) {
        String t = s.replace('\n', ' ');
        return t.length() <= 24 ? t : t.substring(0, 24) + "…";
    }

    /** 代码块（``` 包起来的区域）占大半的，翻出来只会更乱，直接跳过。 */
    private static boolean isCodeHeavy(String text) {
        int fence = text.indexOf("```");
        if (fence < 0) return false;
        int closed = text.indexOf("```", fence + 3);
        if (closed < 0) return text.length() - fence > text.length() * 0.6f;
        int codeChars = closed - fence;
        return codeChars > text.length() * 0.6f;
    }

    private static final java.util.concurrent.atomic.AtomicLong LAST_WARN = new java.util.concurrent.atomic.AtomicLong();

    /** 同类提示 60s 内只打一次，别把日志刷满。 */
    private static void warnOnce(String message) {
        long now = System.currentTimeMillis();
        long last = LAST_WARN.get();
        if (now - last < 60_000L) return;
        if (LAST_WARN.compareAndSet(last, now)) android.util.Log.w(TAG, message);
    }

    private static String describe(Throwable t) {
        if (t == null) return "未知错误";
        if (t instanceof TranslationException) return ((TranslationException) t).userMessage();
        String msg = t.getMessage();
        return t.getClass().getSimpleName() + (msg == null ? "" : "：" + msg);
    }

    public static void reset() {
        // 热重载会换掉 ClassLoader，但已经写进消息里的译文还留在屏幕上。
        // 这里不再擦除：标记 span 改成按类名识别，新实例照样认得出旧译文；
        // 先擦再补反而会出现"部分行写不进去 → 这几条消息没译文"的空窗。
        TRANSLATED.clear();
        FAILED.clear();
        INFLIGHT.clear();
        VIEWS.clear();
        VIEW_ORDER.clear();
        setTextMethod = null;
    }

    /** 把窗口里所有消息的译文尾巴摘掉，恢复成原始渲染文本。 */
    public static void stripAllViews() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            Scheduler.MainThread.post(TextRenderHook::stripAllViews);
            return;
        }
        // 直接扫窗口：热重载后 VIEWS 已经清空，靠它找不到旧译文。
        try {
            for (View root : rootViews()) stripInTree(root, 0);
        } catch (Throwable ignored) {
        }
    }

    private static void stripInTree(View v, int depth) {
        if (v == null || depth > 64) return;
        try {
            if (v instanceof TextView) {
                CharSequence cur = ((TextView) v).getText();
                if (cur instanceof Spanned) {
                    CharSequence base = stripMarks((Spanned) cur);
                    if (base != null) writeBack(v, base);
                }
            }
            if (v instanceof android.view.ViewGroup) {
                android.view.ViewGroup g = (android.view.ViewGroup) v;
                for (int i = 0; i < g.getChildCount(); i++) stripInTree(g.getChildAt(i), depth + 1);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * 重新翻译当前窗口里已经渲染出来的消息。
     *
     * <p>热重载会换掉类加载器，旧类记着的视图引用新类拿不到；这里改成从窗口根视图
     * 直接遍历出所有 MessageContentView，绕开"必须等 RecyclerView 重新绑定"的限制。
     * 反射失败就静默放弃，退化成等下一次渲染。
     */
    public static void retranslateVisible() {
        Config.Snapshot cfg = HookBridge.get().config();
        if (cfg == null || !cfg.enabled) return;
        Runnable task = () -> {
            int[] seen = new int[1];
            int processed = 0;
            try {
                // 只做遍历补翻：不能调 RecyclerView.notifyDataSetChanged()，
                // 那样会让行在布局过程中重绑，文字会被省略号截断。
                for (View root : rootViews()) {
                    processed += walkAndTranslate(root, 0, seen);
                }
            } catch (Throwable t) {
                android.util.Log.w(TAG, "重新翻译可见消息失败: " + t);
            }
            if (processed > 0 || seen[0] > 0) {
                android.util.Log.i(TAG, "已重新处理 " + processed + " 条可见消息（共找到 "
                        + seen[0] + " 个消息视图）");
            }
        };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            task.run();
        } else {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(task);
        }
    }

    private static List<View> rootViews() {
        List<View> out = new ArrayList<>();
        try {
            Class<?> cls = Class.forName("android.view.WindowManagerGlobal");
            Object inst = cls.getDeclaredMethod("getInstance").invoke(null);
            java.lang.reflect.Field views = cls.getDeclaredField("mViews");
            views.setAccessible(true);
            Object value = views.get(inst);
            if (value instanceof List) {
                for (Object o : (List<?>) value) {
                    if (o instanceof View) out.add((View) o);
                }
            }
        } catch (Throwable t) {
            android.util.Log.w(TAG, "拿不到根视图: " + t);
        }
        return out;
    }

    private static int walkAndTranslate(View v, int depth, int[] seen) {
        if (v == null || depth > 64) return 0;
        try {
            if (CLS_MESSAGE_CONTENT_VIEW.equals(v.getClass().getName()) && v instanceof TextView) {
                seen[0]++;
                CharSequence cur = ((TextView) v).getText();
                if (cur == null || cur.length() == 0) return 0;
                // 已经有译文的行不要重写：重写只会多一次布局，没收益
                if (cur instanceof Spanned && cutOf((Spanned) cur) >= 0) return 0;
                onRendered(v, cur);
                return 1;
            }
            if (v instanceof android.view.ViewGroup) {
                android.view.ViewGroup group = (android.view.ViewGroup) v;
                int count = 0;
                for (int i = 0; i < group.getChildCount(); i++) {
                    count += walkAndTranslate(group.getChildAt(i), depth + 1, seen);
                }
                return count;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    /** 配置变化：关闭自动翻译时，立刻把已经插进消息里的译文撤掉。 */
    public static void onConfigChanged(Config.Snapshot next) {
        if (next == null || next.enabled) return;
        TRANSLATED.clear();
        FAILED.clear();
        stripAllViews();
    }

    /** 标记 span：用来识别「这段文本已经是我们生成的了」。 */
    public static final class TranslationSpan {
    }
}
