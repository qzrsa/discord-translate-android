package io.github.qzrsa.dctranslate.hooks;

import android.view.View;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 记录"某个消息键当前由哪个视图、通过哪个方法渲染"，
 * 状态变化时重放同一次调用即可让 Discord 重新生成这一段文本。
 */
public final class RerenderRegistry {

    private static final int MAX_MESSAGES = 1024;
    private static final Map<String, List<Target>> TARGETS = new ConcurrentHashMap<>();

    private static final class Target {
        final WeakReference<View> contentView;
        final WeakReference<Object> invocationTarget;
        final Method method;
        final Object[] args;

        Target(View view, Object target, Method method, Object[] args) {
            this.contentView = new WeakReference<>(view);
            this.invocationTarget = new WeakReference<>(target);
            this.method = method;
            this.args = args.clone();
        }
    }

    private RerenderRegistry() {
    }

    public static void register(String key, View view, Object target, Method method, Object[] args) {
        if (key == null || view == null || target == null || method == null || args == null) return;
        pruneIfNeeded();
        List<Target> list = TARGETS.computeIfAbsent(key, k -> new ArrayList<>(2));
        synchronized (list) {
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).contentView.get() == view) {
                    list.set(i, new Target(view, target, method, args));
                    return;
                }
            }
            list.add(new Target(view, target, method, args));
        }
    }

    public static void clear() {
        TARGETS.clear();
    }

    static boolean stillBound(String key, String boundKey) {
        if (key == null || boundKey == null || key.equals(boundKey)) return true;
        if (HookBridge.isEmbedKey(key) && HookBridge.isEmbedKey(boundKey)) {
            return HookBridge.embedRowOf(key).equals(HookBridge.embedRowOf(boundKey));
        }
        return false;
    }

    public static void rerender(String key) {
        if (key == null) return;
        List<Target> list = TARGETS.get(key);
        if (list == null) return;
        synchronized (list) {
            Iterator<Target> it = list.iterator();
            while (it.hasNext()) {
                Target target = it.next();
                View view = target.contentView.get();
                if (view == null || !stillBound(key, HookBridge.get().messageIdOf(view))) {
                    it.remove();
                    continue;
                }
                Object invocationTarget = target.invocationTarget.get();
                if (invocationTarget == null) {
                    it.remove();
                    continue;
                }
                HookBridge.get().requestRerender(view, key, invocationTarget, target.method, target.args);
            }
            if (list.isEmpty()) TARGETS.remove(key, list);
        }
    }

    private static void pruneIfNeeded() {
        if (TARGETS.size() < MAX_MESSAGES) return;
        Iterator<Map.Entry<String, List<Target>>> it = TARGETS.entrySet().iterator();
        while (it.hasNext()) {
            List<Target> value = it.next().getValue();
            synchronized (value) {
                value.removeIf(t -> t.contentView.get() == null);
                if (value.isEmpty()) it.remove();
                else if (TARGETS.size() < MAX_MESSAGES) return;
            }
        }
        Iterator<String> keys = TARGETS.keySet().iterator();
        if (keys.hasNext()) {
            keys.next();
            keys.remove();
        }
    }
}
