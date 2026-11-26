package io.github.qzrsa.dctranslate.core;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** 每条消息（或 embed/poll 子项）的翻译状态机。 */
public final class StateStore {

    public enum Status {
        IDLE, TRANSLATING, TRANSLATED, FAILED
    }

    public static final class Entry {
        public final String key;
        public volatile String contentHash;
        public volatile String originalText;
        public volatile String translatedText;
        public volatile String lastError;
        public volatile Status status = Status.IDLE;
        public volatile boolean showingOriginal = false;

        Entry(String key, String contentHash, String originalText) {
            this.key = key;
            this.contentHash = contentHash;
            this.originalText = originalText;
        }
    }

    private static final int MAX_ENTRIES = 512;
    private static final StateStore INSTANCE = new StateStore();

    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
    private final AtomicInteger generation = new AtomicInteger(1);

    private StateStore() {
    }

    public static StateStore get() {
        return INSTANCE;
    }

    public int generation() {
        return generation.get();
    }

    /** 配置变更或模块重载：整体作废旧状态。 */
    public void onNewGeneration() {
        generation.incrementAndGet();
        entries.clear();
    }

    public Entry obtain(String key, String contentHash, String originalText) {
        Entry e = entries.get(key);
        if (e == null) {
            if (entries.size() >= MAX_ENTRIES) evict();
            Entry created = new Entry(key, contentHash, originalText);
            Entry prev = entries.putIfAbsent(key, created);
            e = prev != null ? prev : created;
        }
        synchronized (e) {
            if (!contentHash.equals(e.contentHash)) {
                e.contentHash = contentHash;
                e.originalText = originalText;
                e.translatedText = null;
                e.status = Status.IDLE;
                e.showingOriginal = false;
                e.lastError = null;
            } else {
                e.originalText = originalText;
            }
        }
        return e;
    }

    public Entry peek(String key) {
        return key == null ? null : entries.get(key);
    }

    private void evict() {
        Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator();
        int removed = 0;
        while (it.hasNext() && removed < 128) {
            Entry v = it.next().getValue();
            if (v.status == Status.FAILED || v.status == Status.IDLE) {
                it.remove();
                removed++;
            }
        }
    }
}
