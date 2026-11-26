package io.github.qzrsa.dctranslate.core;

import java.util.LinkedHashMap;
import java.util.Map;

/** 译文 LRU 缓存，键为"内容指纹"，跨消息复用同一条文本的翻译结果。 */
public final class TranslationCache {

    private static final int MAX_ENTRIES = 512;
    private static final TranslationCache INSTANCE = new TranslationCache();

    private final Map<String, String> lru = new LinkedHashMap<String, String>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    private TranslationCache() {
    }

    public static TranslationCache get() {
        return INSTANCE;
    }

    public synchronized String get(String key) {
        return key == null ? null : lru.get(key);
    }

    public synchronized void put(String key, String value) {
        if (key == null || value == null || value.isEmpty()) return;
        lru.put(key, value);
    }

    public synchronized void clear() {
        lru.clear();
    }

    public synchronized int size() {
        return lru.size();
    }
}
