package io.github.qzrsa.dctranslate.hooks;

import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** 以对象身份为键、弱引用持有节点对象的映射表（Discord 每次渲染都会新建节点实例）。 */
final class IdentityMessageMap {

    private static final int MAX_ENTRIES = 8192;

    private final ReferenceQueue<Object> collected = new ReferenceQueue<>();
    private final Map<IdentityKey, String> values = new HashMap<>();

    synchronized void put(Object key, String value) {
        if (key == null || value == null) return;
        expunge();
        values.put(new IdentityKey(key, collected), value);
        while (values.size() > MAX_ENTRIES) {
            Iterator<IdentityKey> it = values.keySet().iterator();
            if (!it.hasNext()) break;
            it.next();
            it.remove();
        }
    }

    synchronized String get(Object key) {
        if (key == null) return null;
        expunge();
        return values.get(new IdentityKey(key, null));
    }

    synchronized void clear() {
        values.clear();
        while (collected.poll() != null) {
            // drain
        }
    }

    private void expunge() {
        while (true) {
            IdentityKey k = (IdentityKey) collected.poll();
            if (k == null) return;
            values.remove(k);
        }
    }

    private static final class IdentityKey extends WeakReference<Object> {
        private final int hash;

        IdentityKey(Object referent, ReferenceQueue<Object> queue) {
            super(referent, queue);
            this.hash = System.identityHashCode(referent);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof IdentityKey)) return false;
            Object mine = get();
            return mine != null && mine == ((IdentityKey) other).get();
        }
    }
}
