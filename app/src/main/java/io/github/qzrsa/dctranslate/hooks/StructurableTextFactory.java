package io.github.qzrsa.dctranslate.hooks;

import io.github.qzrsa.dctranslate.core.Reflect;

import java.lang.reflect.Constructor;
import java.util.List;

/** 构造 Discord 的 StructurableText 实例：译文回填与纯文本包装都从这里走。 */
public final class StructurableTextFactory {

    private static volatile Class<?> annotatedClass;
    private static volatile Constructor<?> annotatedCtor;
    private static volatile Constructor<?> primitiveCtor;

    private StructurableTextFactory() {
    }

    public static void init(ClassLoader cl) {
        Class<?> primitive = Reflect.loadClass(cl, "com.discord.chat.bridge.structurabletext.PrimitiveStructurableText");
        annotatedClass = Reflect.loadClass(cl, "com.discord.chat.bridge.structurabletext.AnnotatedStructurableText");
        primitiveCtor = ctor(primitive, String.class);
        annotatedCtor = ctor(annotatedClass, List.class);
    }

    public static void reset() {
        annotatedClass = null;
        annotatedCtor = null;
        primitiveCtor = null;
    }

    private static Constructor<?> ctor(Class<?> cls, Class<?>... types) {
        if (cls == null) return null;
        try {
            Constructor<?> c = cls.getDeclaredConstructor(types);
            c.setAccessible(true);
            return c;
        } catch (Throwable t) {
            return null;
        }
    }

    public static Object primitive(String text) {
        Constructor<?> c = primitiveCtor;
        if (c == null || text == null) return null;
        try {
            return c.newInstance(text);
        } catch (Throwable t) {
            return null;
        }
    }

    public static Object annotated(List<?> nodes) {
        Constructor<?> c = annotatedCtor;
        if (c == null || nodes == null) return null;
        try {
            return c.newInstance(nodes);
        } catch (Throwable t) {
            return null;
        }
    }

    public static Object forTranslation(Object source, String translated) {
        if (source == null || translated == null) return null;
        if (ContentNodes.isAnnotated(source)) {
            List<Object> rebuilt = ContentNodes.replaceText(ContentNodes.listOf(source), translated);
            return rebuilt == null ? null : annotated(rebuilt);
        }
        if (ContentNodes.isPrimitive(source)) return primitive(translated);
        return null;
    }
}
