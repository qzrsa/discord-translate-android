package io.github.qzrsa.dctranslate.hooks;

import io.github.qzrsa.dctranslate.core.Reflect;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * 借用 Discord 自己的 NestedClickableSpan 接口包装点击回调，
 * 这样点击不会触发整条消息的点击（不会误开图片/链接）。
 */
public final class ClickSpanFactory {

    private static final String CLS_NESTED_CLICKABLE =
            "com.discord.react_gesture_handler.nested_touch.NestedClickableSpan";
    private static final String CLS_TOUCH_PRIORITY =
            "com.discord.react_gesture_handler.nested_touch.NestedClickableSpan$TouchPriority";

    private ClickSpanFactory() {
    }

    public static Object create(ClassLoader cl, final String key) {
        if (cl == null || key == null) return null;
        Class<?> iface = Reflect.loadClass(cl, CLS_NESTED_CLICKABLE);
        if (iface == null || !iface.isInterface()) return null;
        final Object high = highPriority(cl);
        try {
            return Proxy.newProxyInstance(cl, new Class<?>[]{iface}, new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) {
                    switch (method.getName()) {
                        case "onClick":
                            HookBridge.get().onChipClicked(key);
                            return null;
                        case "getTouchPriority":
                            return high;
                        case "onLongClick":
                            return Boolean.FALSE;
                        case "toString":
                            return "TranslateChip(" + key + ")";
                        case "equals":
                            return args != null && args.length == 1 && proxy == args[0];
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        default:
                            return null;
                    }
                }
            });
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object highPriority(ClassLoader cl) {
        Class<?> cls = Reflect.loadClass(cl, CLS_TOUCH_PRIORITY);
        if (cls == null || !cls.isEnum()) return null;
        try {
            for (Object c : cls.getEnumConstants()) {
                if (c instanceof Enum && "HIGH".equals(((Enum<?>) c).name())) return c;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
