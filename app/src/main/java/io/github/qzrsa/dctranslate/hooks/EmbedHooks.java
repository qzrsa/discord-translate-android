package io.github.qzrsa.dctranslate.hooks;

import android.view.View;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.qzrsa.dctranslate.core.Reflect;
import io.github.qzrsa.dctranslate.core.StateStore;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** 链接卡片（Rich Embed）与帖子预览（Post Preview Embed）的翻译 hook。 */
public final class EmbedHooks {

    private static final String CLS_EMBED_ACCESSORY =
            "com.discord.chat.presentation.message.messagepart.EmbedMessageAccessory";
    private static final String CLS_EMBED_HOLDER =
            "com.discord.chat.presentation.message.viewholder.EmbedViewHolder";
    private static final String CLS_POST_PREVIEW =
            "com.discord.chat.bridge.postpreviewembed.PostPreviewEmbed";
    private static final String CLS_POST_PREVIEW_HOLDER =
            "com.discord.chat.presentation.message.viewholder.PostPreviewEmbedViewHolder";
    private static final String CLS_POST_PREVIEW_VIEW =
            "com.discord.chat.presentation.message.view.PostPreviewEmbedView";

    private static final int EMBED_BIND_PARAMS = 9;
    private static final int POST_PREVIEW_BIND_PARAMS = 3;
    private static final int POST_PREVIEW_SET_PARAMS = 16;
    private static final int MAX_FIELDS = 25;

    private EmbedHooks() {
    }

    public static List<XposedInterface.HookHandle> install(XposedModule module, ClassLoader cl) {
        List<XposedInterface.HookHandle> out = new ArrayList<>(3);
        if (!HookBridge.get().config().embeds) return out;
        installRichEmbed(module, cl, out);
        installPostPreviewBind(module, cl, out);
        installPostPreviewSet(module, cl, out);
        return out;
    }

    private static void installRichEmbed(XposedModule module, ClassLoader cl, List<XposedInterface.HookHandle> out) {
        Class<?> holder = Reflect.loadClass(cl, CLS_EMBED_HOLDER);
        Class<?> accessory = Reflect.loadClass(cl, CLS_EMBED_ACCESSORY);
        if (holder == null || accessory == null) return;
        Method bind = Reflect.findMethodAt(holder, "bind", EMBED_BIND_PARAMS, 1, accessory);
        if (bind == null) return;

        out.add(module.hook(bind)
                .setId("dct.embedBind")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    View itemView = asView(Reflect.getField(chain.getThisObject(), "itemView"));
                    ChipInjector.enterHost(itemView);
                    try {
                        if (!HookBridge.get().isRerendering()) richEmbedPre(chain, bind, itemView);
                    } catch (Throwable ignored) {
                    }
                    try {
                        return chain.proceed();
                    } finally {
                        ChipInjector.exitHost();
                    }
                }));
    }

    private static void richEmbedPre(XposedInterface.Chain chain, Method method, View itemView) {
        Object accessory = chain.getArg(1);
        if (accessory == null) return;
        String messageId = Reflect.callString(accessory, "getMessageId");
        if (!HookBridge.looksLikeSnowflake(messageId)) return;
        Object embed = Reflect.call(Reflect.findMethod(accessory.getClass(), "getEmbed", 0), accessory);
        if (embed == null) return;

        Object self = chain.getThisObject();
        Object[] args = chain.getArgs().toArray();
        String firstKey = registerEmbedText(itemView, messageId, embed, "getDescription", self, method, args);
        if (firstKey == null) {
            firstKey = registerEmbedText(itemView, messageId, embed, "getTitle", self, method, args);
        }
        String fieldKey = registerEmbedFields(itemView, messageId, embed, self, method, args);
        String key = firstKey != null ? firstKey : fieldKey;
        if (key != null) HookBridge.get().markEmbedIconKey(key);
    }

    private static String registerEmbedText(View view, String messageId, Object node, String getter,
                                            Object self, Method method, Object[] args) {
        Object text = Reflect.call(Reflect.findMethod(node.getClass(), getter, 0), node);
        if (text == null) return null;
        String key = HookBridge.get().embedStateKey(messageId, text);
        if (key == null) return null;
        HookBridge.get().rememberContent(key, text);
        if (view != null) HookBridge.get().bindView(view, key);
        RerenderRegistry.register(key, view, self, method, args);
        HookBridge.get().onMessageBound(view, key, text);
        return key;
    }

    private static String registerEmbedFields(View view, String messageId, Object embed,
                                              Object self, Method method, Object[] args) {
        Object fields = Reflect.call(Reflect.findMethod(embed.getClass(), "getFields", 0), embed);
        if (!(fields instanceof List)) return null;
        String first = null;
        int count = 0;
        for (Object field : (List<?>) fields) {
            if (field == null) continue;
            if (++count > MAX_FIELDS) break;
            String name = registerEmbedText(view, messageId, field, "getName", self, method, args);
            if (first == null) first = name;
            String value = registerEmbedText(view, messageId, field, "getValue", self, method, args);
            if (first == null) first = value;
        }
        return first;
    }

    private static void installPostPreviewBind(XposedModule module, ClassLoader cl, List<XposedInterface.HookHandle> out) {
        Class<?> holder = Reflect.loadClass(cl, CLS_POST_PREVIEW_HOLDER);
        Class<?> preview = Reflect.loadClass(cl, CLS_POST_PREVIEW);
        if (holder == null || preview == null) return;
        Method bind = Reflect.findMethodAt(holder, "bind", POST_PREVIEW_BIND_PARAMS, 0, preview);
        if (bind == null) return;

        out.add(module.hook(bind)
                .setId("dct.postPreviewBind")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    View itemView = asView(Reflect.getField(chain.getThisObject(), "itemView"));
                    ChipInjector.enterHost(itemView);
                    try {
                        if (!HookBridge.get().isRerendering()) postPreviewPre(chain, bind, itemView);
                    } catch (Throwable ignored) {
                    }
                    try {
                        return chain.proceed();
                    } finally {
                        ChipInjector.exitHost();
                    }
                }));
    }

    private static void postPreviewPre(XposedInterface.Chain chain, Method method, View itemView) {
        Object preview = chain.getArg(0);
        if (preview == null) return;
        String messageId = Reflect.callString(preview, "getMessageId");
        String title = Reflect.callString(preview, "getTitle");
        if (!HookBridge.looksLikeSnowflake(messageId) || title == null) return;
        String key = HookBridge.get().embedTextStateKey(messageId, title);
        Object primitive = StructurableTextFactory.primitive(title);
        if (key == null || primitive == null) return;

        Object self = chain.getThisObject();
        Object[] args = chain.getArgs().toArray();
        if (itemView != null) HookBridge.get().bindView(itemView, key);
        RerenderRegistry.register(key, itemView, self, method, args);
        HookBridge.get().onMessageBound(itemView, key, primitive);
        HookBridge.get().rememberIconOnlyContent(key,
                Reflect.call(Reflect.findMethod(preview.getClass(), "getFooter", 0), preview));
    }

    private static void installPostPreviewSet(XposedModule module, ClassLoader cl, List<XposedInterface.HookHandle> out) {
        Class<?> view = Reflect.loadClass(cl, CLS_POST_PREVIEW_VIEW);
        if (view == null) return;
        Method target = null;
        for (Method m : view.getDeclaredMethods()) {
            if (!m.getName().startsWith("setPostPreviewEmbed") || m.getName().contains("$")) continue;
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length == POST_PREVIEW_SET_PARAMS && ps[0] == String.class) {
                m.setAccessible(true);
                target = m;
                break;
            }
        }
        if (target == null) return;

        out.add(module.hook(target)
                .setId("dct.postPreviewSet")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object[] args = chain.getArgs().toArray();
                    try {
                        if (args.length >= 2 && args[0] instanceof String && args[1] instanceof String) {
                            String key = HookBridge.get().embedTextStateKey((String) args[0], (String) args[1]);
                            StateStore.Entry entry = StateStore.get().peek(key);
                            if (entry != null && entry.status == StateStore.Status.TRANSLATED
                                    && !entry.showingOriginal && entry.translatedText != null) {
                                String prefix = HookBridge.get().config().prefix;
                                args[1] = (prefix == null ? "" : prefix) + entry.translatedText;
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    return chain.proceed(args);
                }));
    }

    private static View asView(Object o) {
        return o instanceof View ? (View) o : null;
    }
}
