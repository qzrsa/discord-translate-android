package io.github.qzrsa.dctranslate.core;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** 反射工具：所有调用都吞掉异常并返回 null，避免把 Discord 内部实现变化放大成崩溃。 */
public final class Reflect {

    private Reflect() {
    }

    public static Class<?> loadClass(ClassLoader cl, String name) {
        if (cl == null) return null;
        try {
            return Class.forName(name, false, cl);
        } catch (Throwable t) {
            return null;
        }
    }

    public static Method findMethod(Class<?> cls, String prefix, int paramCount, Class<?>... types) {
        if (cls == null) return null;
        for (Method m : cls.getDeclaredMethods()) {
            if (!m.getName().startsWith(prefix)) continue;
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length != paramCount) continue;
            boolean ok = true;
            for (int i = 0; i < types.length && i < ps.length; i++) {
                Class<?> want = types[i];
                if (want != null && !ps[i].isAssignableFrom(want) && !want.isAssignableFrom(ps[i])) {
                    ok = false;
                    break;
                }
            }
            if (!ok) continue;
            m.setAccessible(true);
            return m;
        }
        return null;
    }

    public static Method findMethodAt(Class<?> cls, String name, int paramCount, int index, Class<?> type) {
        if (cls == null) return null;
        for (Method m : cls.getDeclaredMethods()) {
            if (!m.getName().equals(name)) continue;
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length != paramCount || index >= ps.length) continue;
            if (type != null && !ps[index].isAssignableFrom(type) && !type.isAssignableFrom(ps[index])) continue;
            m.setAccessible(true);
            return m;
        }
        return null;
    }

    public static Method findStringGetter(Class<?> cls, String prefix) {
        if (cls == null) return null;
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getParameterTypes().length == 0 && m.getName().startsWith(prefix)
                    && m.getReturnType() == String.class) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    public static Object getField(Object obj, String name) {
        if (obj == null) return null;
        for (Class<?> c = obj.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(obj);
            } catch (NoSuchFieldException ignored) {
                // 继续向父类找
            } catch (Throwable t) {
                return null;
            }
        }
        return null;
    }

    public static Object call(Method m, Object target, Object... args) {
        if (m == null) return null;
        try {
            return m.invoke(target, args);
        } catch (Throwable t) {
            return null;
        }
    }

    public static String callString(Object target, String prefix) {
        if (target == null) return null;
        Object v = call(findStringGetter(target.getClass(), prefix), target);
        return v instanceof String ? (String) v : null;
    }

    public static boolean isInstanceOfName(Object obj, String className) {
        if (obj == null) return false;
        for (Class<?> c = obj.getClass(); c != null; c = c.getSuperclass()) {
            if (className.equals(c.getName())) return true;
        }
        return false;
    }
}
