package io.github.qzrsa.dctranslate.hooks;

import android.view.View;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.qzrsa.dctranslate.core.Config;
import io.github.qzrsa.dctranslate.core.EnglishDetector;
import io.github.qzrsa.dctranslate.core.Scheduler;
import io.github.qzrsa.dctranslate.core.StateStore;
import io.github.qzrsa.dctranslate.core.TextExtractor;
import io.github.qzrsa.dctranslate.core.TranslationCache;
import io.github.qzrsa.dctranslate.core.TranslationException;
import io.github.qzrsa.dctranslate.translate.JsonApiEngine;

/** 翻译业务总线：把 hook 事件、状态机、调度器与重渲染串起来。 */
public final class HookBridge {

    private static final String EMBED_KEY_PREFIX = "\u0000embed\u0000";
    private static final String SEGMENT_SUFFIX = "\u0000seg2";
    private static final int SNOWFLAKE_MIN = 15;
    private static final int SNOWFLAKE_MAX = 21;

    private static final HookBridge INSTANCE = new HookBridge();
    private static final ThreadLocal<Boolean> RERENDERING = new ThreadLocal<>();

    private final Map<View, String> viewToKey = bounded(1024);
    private final Map<String, Object> rawContent = bounded(512);
    private final Map<String, WeakReference<View>> lastView = bounded(512);
    private final IdentityMessageMap contentIdentityToKey = new IdentityMessageMap();
    private final IdentityMessageMap iconOnlyContentToKey = new IdentityMessageMap();
    private final Set<String> embedIconKeys = Collections.newSetFromMap(new ConcurrentHashMap<>());

    private volatile Config.Snapshot config = Config.read(null);
    private volatile Scheduler.Engine engine = new JsonApiEngine(config);

    private HookBridge() {
    }

    public static HookBridge get() {
        return INSTANCE;
    }

    private static <K, V> Map<K, V> bounded(final int max) {
        return Collections.synchronizedMap(new LinkedHashMap<K, V>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > max;
            }
        });
    }

    public Config.Snapshot config() {
        return config;
    }

    public Scheduler.Engine engine() {
        return engine;
    }

    public void updateConfig(Config.Snapshot next) {
        if (next == null) return;
        Config.Snapshot prev = config;
        config = next;
        Scheduler.get().setMaxConcurrency(next.maxConcurrency);
        if (prev == null || !prev.version().equals(next.version())) {
            StateStore.get().onNewGeneration();
            TranslationCache.get().clear();
        }
        engine = new JsonApiEngine(next);
        try {
            TextRenderHook.onConfigChanged(next);
        } catch (Throwable ignored) {
        }
    }

    public void reset() {
        viewToKey.clear();
        rawContent.clear();
        lastView.clear();
        contentIdentityToKey.clear();
        iconOnlyContentToKey.clear();
        embedIconKeys.clear();
    }

    // ---------------- 视图 ↔ 消息键 ----------------

    public void bindView(View view, String key) {
        if (view == null || key == null) return;
        String previous = viewToKey.put(view, key);
        if (previous != null && !previous.equals(key)) {
            WeakReference<View> ref = lastView.get(previous);
            if (ref != null && ref.get() == view) lastView.remove(previous);
        }
        lastView.put(key, new WeakReference<>(view));
    }

    public String messageIdOf(View view) {
        return view == null ? null : viewToKey.get(view);
    }

    public void rememberContent(String key, Object structurableText) {
        if (key == null || structurableText == null) return;
        contentIdentityToKey.put(structurableText, key);
    }

    public String resolveMessageId(Object structurableText) {
        return structurableText == null ? null : contentIdentityToKey.get(structurableText);
    }

    public void rememberIconOnlyContent(String key, Object structurableText) {
        if (key == null || structurableText == null) return;
        iconOnlyContentToKey.put(structurableText, key);
    }

    public String resolveIconOnlyKey(Object structurableText) {
        return structurableText == null ? null : iconOnlyContentToKey.get(structurableText);
    }

    // ---------------- embed 子项键 ----------------

    public String embedStateKey(String rowKey, Object structurableText) {
        TextExtractor.Result r = TextExtractor.extract(structurableText);
        if (r == null || r.text.trim().isEmpty()) return null;
        return rowKey + EMBED_KEY_PREFIX + hashOf(r);
    }

    public String embedTextStateKey(String rowKey, String text) {
        if (text == null || text.trim().isEmpty()) return null;
        return rowKey + EMBED_KEY_PREFIX + Scheduler.contentHash(text, config.version());
    }

    public static boolean isEmbedKey(String key) {
        return key != null && key.contains(EMBED_KEY_PREFIX);
    }

    public static String embedRowOf(String key) {
        if (key == null) return null;
        int idx = key.indexOf(EMBED_KEY_PREFIX);
        return idx >= 0 ? key.substring(0, idx) : key;
    }

    public void markEmbedIconKey(String key) {
        if (key != null) embedIconKeys.add(key);
    }

    public boolean isEmbedIconKey(String key) {
        return key != null && embedIconKeys.contains(key);
    }

    private String hashOf(TextExtractor.Result r) {
        String text = r.segmentCount >= 2 ? r.text + SEGMENT_SUFFIX : r.text;
        return Scheduler.contentHash(text, config.version());
    }

    // ---------------- 重渲染 ----------------

    public boolean isRerendering() {
        return Boolean.TRUE.equals(RERENDERING.get());
    }

    public void interceptRender(View view, Object structurableText) {
        if (view == null || structurableText == null) return;
        String key = viewToKey.get(view);
        if (key != null) rememberContent(key, structurableText);
    }

    public void requestRerender(final View view, final String key, final Object target,
                                final Method method, final Object[] args) {
        if (target == null || method == null || args == null) return;
        if (view != null && key != null && !RerenderRegistry.stillBound(key, messageIdOf(view))) return;
        Runnable task = () -> invokeRerender(view, key, target, method, args);
        if (target instanceof View && ((View) target).post(task)) return;
        task.run();
    }

    private void invokeRerender(View view, String key, Object target, Method method, Object[] args) {
        View host = view != null ? view : (target instanceof View ? (View) target : null);
        RERENDERING.set(Boolean.TRUE);
        try {
            method.invoke(target, args);
        } catch (Throwable ignored) {
        } finally {
            RERENDERING.remove();
        }
        RowRefresher.postInvalidateRow(this::messageIdOf, key, host);
    }

    // ---------------- 翻译流程 ----------------

    public void onMessageBound(View view, String key, Object structurableText) {
        if (key == null || structurableText == null) return;
        TextExtractor.Result ex = TextExtractor.extract(structurableText);
        if (ex == null || ex.text.trim().isEmpty()) return;

        Config.Snapshot cfg = config;
        String hash = hashOf(ex);
        StateStore.Entry entry = StateStore.get().obtain(key, hash, ex.text);
        rawContent.put(key, structurableText);
        if (view != null) lastView.put(key, new WeakReference<>(view));

        if (!cfg.enabled) return;
        if (entry.status == StateStore.Status.TRANSLATING
                || entry.status == StateStore.Status.TRANSLATED
                || entry.status == StateStore.Status.FAILED) {
            return;
        }
        if (!cfg.isUsable()) return; // 未配置接口时静默跳过，不打扰阅读

        String cached = TranslationCache.get().get(hash);
        if (cached != null) {
            entry.translatedText = cached;
            entry.status = StateStore.Status.TRANSLATED;
            entry.showingOriginal = false;
            RerenderRegistry.rerender(key);
            return;
        }

        EnglishDetector.Verdict verdict =
                EnglishDetector.evaluate(ex.text, ex.textNodeCount, ex.opaqueNodeCount, ex.codeHeavy);
        if (!verdict.shouldTranslate) return;

        entry.status = StateStore.Status.TRANSLATING;
        RerenderRegistry.rerender(key);
        Scheduler.get().submit(key, hash, ex.text, engine,
                (generation, contentHash) -> {
                    StateStore.Entry current = StateStore.get().peek(key);
                    return generation == StateStore.get().generation()
                            && config.enabled
                            && current != null
                            && contentHash.equals(current.contentHash);
                },
                this::onTranslateResult);
    }

    private void onTranslateResult(String key, boolean valid, String translation, Throwable error) {
        StateStore.Entry entry = StateStore.get().peek(key);
        if (entry == null) return;
        if (!valid) {
            if (entry.status == StateStore.Status.TRANSLATING) {
                entry.status = entry.translatedText != null
                        ? StateStore.Status.TRANSLATED : StateStore.Status.IDLE;
            }
            RerenderRegistry.rerender(key);
            return;
        }
        if (error != null || translation == null || translation.isEmpty()) {
            entry.status = StateStore.Status.FAILED;
            entry.lastError = describe(error);
        } else {
            entry.translatedText = translation;
            entry.status = StateStore.Status.TRANSLATED;
            entry.showingOriginal = false;
            TranslationCache.get().put(entry.contentHash, translation);
        }
        RerenderRegistry.rerender(key);
    }

    private static String describe(Throwable t) {
        if (t == null) return "未知错误";
        if (t instanceof TranslationException) return ((TranslationException) t).userMessage();
        String msg = t.getMessage();
        return t.getClass().getSimpleName() + (msg == null ? "" : "：" + msg);
    }

    public void toggleShowingOriginal(String key) {
        StateStore.Entry entry = StateStore.get().peek(key);
        if (entry == null || entry.status != StateStore.Status.TRANSLATED || entry.translatedText == null) return;
        entry.showingOriginal = !entry.showingOriginal;
        RerenderRegistry.rerender(key);
    }

    public void onChipClicked(String key) {
        StateStore.Entry entry = StateStore.get().peek(key);
        if (entry == null) return;
        switch (entry.status) {
            case TRANSLATED:
                toggleShowingOriginal(key);
                break;
            case FAILED:
                retry(key);
                break;
            default:
                break;
        }
    }

    public void retry(String key) {
        StateStore.Entry entry = StateStore.get().peek(key);
        Object content = rawContent.get(key);
        if (entry == null || content == null) return;
        entry.status = StateStore.Status.IDLE;
        entry.lastError = null;
        RerenderRegistry.rerender(key);
        WeakReference<View> ref = lastView.get(key);
        onMessageBound(ref != null ? ref.get() : null, key, content);
    }

    /** 译文展示文本（含用户自定义前缀）；返回 null 表示应显示原文。 */
    public String displayText(StateStore.Entry entry) {
        if (entry == null || entry.status != StateStore.Status.TRANSLATED || entry.translatedText == null) return null;
        if (entry.showingOriginal) return null;
        String prefix = config.prefix;
        if (prefix == null || prefix.isEmpty()) return entry.translatedText;
        return prefix + entry.translatedText;
    }

    public static boolean looksLikeSnowflake(String s) {
        if (s == null) return false;
        int len = s.length();
        if (len < SNOWFLAKE_MIN || len > SNOWFLAKE_MAX) return false;
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }
}
