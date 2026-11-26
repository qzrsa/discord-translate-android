package io.github.qzrsa.dctranslate.hooks;

import android.view.View;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.qzrsa.dctranslate.core.Reflect;
import io.github.qzrsa.dctranslate.core.StateStore;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** 消息正文、引用预览的 hook。 */
public final class MessageHooks {

    private static final String CLS_CONTENT_ACCESSORY =
            "com.discord.chat.presentation.message.messagepart.MessageContentAccessory";
    private static final String CLS_CONTENT_VIEW_HOLDER =
            "com.discord.chat.presentation.message.viewholder.MessageContentViewHolder";
    private static final String CLS_MESSAGE_CONTENT_VIEW =
            "com.discord.chat.presentation.message.view.MessageContentView";
    private static final String CLS_MESSAGE_MARGINS =
            "com.discord.chat.presentation.message.messagepart.MessageMargins";
    private static final String CLS_REPLY_PREVIEW =
            "com.discord.chat.presentation.message.MessageViewReplyPreview";
    private static final String CLS_STRUCTURABLE =
            "com.discord.chat.bridge.structurabletext.StructurableText";
    private static final String CLS_TEXT_UTILS =
            "com.discord.chat.presentation.textutils.TextUtilsKt";

    private static final int BIND_PARAM_COUNT = 17;
    private static final int EXPANDED_PARAM_COUNT_MIN = 20;

    private MessageHooks() {
    }

    public static List<XposedInterface.HookHandle> install(XposedModule module, ClassLoader cl) {
        List<XposedInterface.HookHandle> handles = new ArrayList<>(4);
        probe(cl, CLS_CONTENT_ACCESSORY, CLS_CONTENT_VIEW_HOLDER, CLS_MESSAGE_CONTENT_VIEW,
                CLS_MESSAGE_MARGINS, CLS_REPLY_PREVIEW, CLS_STRUCTURABLE, CLS_TEXT_UTILS);
        installBind(module, cl, handles);
        installExpandedRender(module, cl, handles);
        installToSpannable(module, cl, handles);
        installReply(module, cl, handles);
        return handles;
    }

    private static void probe(ClassLoader cl, String... names) {
        for (String name : names) {
            try {
                Class<?> c = Class.forName(name, false, cl);
                android.util.Log.i("DCTranslate", "probe OK  " + name);
            } catch (Throwable t) {
                android.util.Log.w("DCTranslate", "probe FAIL " + name);
            }
        }
        dump(cl, CLS_MESSAGE_CONTENT_VIEW);
        dump(cl, CLS_REPLY_PREVIEW);
    }

    private static void dump(ClassLoader cl, String name) {
        try {
            Class<?> c = Class.forName(name, false, cl);
            android.util.Log.i("DCTranslate", "== dump " + name);
            for (Method m : c.getDeclaredMethods()) {
                StringBuilder sb = new StringBuilder("   ").append(m.getName()).append('(');
                Class<?>[] ps = m.getParameterTypes();
                for (int i = 0; i < ps.length; i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(ps[i].getName());
                }
                sb.append(") -> ").append(m.getReturnType().getName());
                android.util.Log.i("DCTranslate", sb.toString());
            }
        } catch (Throwable t) {
            android.util.Log.w("DCTranslate", "dump FAIL " + name + " :: " + t);
        }
    }

    private static void installBind(XposedModule module, ClassLoader cl, List<XposedInterface.HookHandle> out) {
        Class<?> holder = Reflect.loadClass(cl, CLS_CONTENT_VIEW_HOLDER);
        if (holder == null) return;
        Method bind = Reflect.findMethod(holder, "bind", BIND_PARAM_COUNT, Reflect.loadClass(cl, CLS_CONTENT_ACCESSORY));
        if (bind == null) bind = Reflect.findMethod(holder, "bind", BIND_PARAM_COUNT);
        if (bind == null) return;
        out.add(module.hook(bind)
                .setId("dct.bind")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    try {
                        bindPre(chain);
                    } catch (Throwable ignored) {
                    }
                    return chain.proceed();
                }));
    }

    private static void bindPre(XposedInterface.Chain chain) {
        Object accessory = chain.getArg(0);
        if (accessory == null) return;
        String messageId = Reflect.callString(accessory, "getMessageId");
        if (!HookBridge.looksLikeSnowflake(messageId)) return;

        Object content = Reflect.call(Reflect.findMethod(accessory.getClass(), "getContent", 0), accessory);
        HookBridge.get().rememberContent(messageId, content);

        Object contentView = Reflect.getField(chain.getThisObject(), "messageContentView");
        if (contentView instanceof View) {
            HookBridge.get().bindView((View) contentView, messageId);
        }
    }

    private static void installExpandedRender(XposedModule module, ClassLoader cl, List<XposedInterface.HookHandle> out) {
        Class<?> view = Reflect.loadClass(cl, CLS_MESSAGE_CONTENT_VIEW);
        Class<?> margins = Reflect.loadClass(cl, CLS_MESSAGE_MARGINS);
        Class<?> structurable = Reflect.loadClass(cl, CLS_STRUCTURABLE);
        if (view == null || margins == null || structurable == null) return;

        Method target = null;
        for (Method m : view.getDeclaredMethods()) {
            if (!m.getName().startsWith("setMessageContent")) continue;
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length < EXPANDED_PARAM_COUNT_MIN) continue;
            if (!(ps[0].isAssignableFrom(margins) || margins.isAssignableFrom(ps[0]))) continue;
            if (!(ps[1].isAssignableFrom(structurable) || structurable.isAssignableFrom(ps[1]))) continue;
            if (target == null || ps.length > target.getParameterCount()) target = m;
        }
        if (target == null) return;
        target.setAccessible(true);
        final Method method = target;

        out.add(module.hook(method)
                .setId("dct.setMessageContent")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    View host = asView(chain.getThisObject());
                    ChipInjector.enterHost(host);
                    try {
                        if (!HookBridge.get().isRerendering() && host != null) {
                            Object content = chain.getArg(1);
                            Object[] args = chain.getArgs().toArray();
                            HookBridge.get().interceptRender(host, content);
                            String key = HookBridge.get().messageIdOf(host);
                            if (key != null) {
                                RerenderRegistry.register(key, host, chain.getThisObject(), method, args);
                                if (content != null) {
                                    HookBridge.get().onMessageBound(host, key, content);
                                }
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    try {
                        return chain.proceed();
                    } finally {
                        ChipInjector.exitHost();
                    }
                }));
    }

    private static void installToSpannable(XposedModule module, ClassLoader cl, List<XposedInterface.HookHandle> out) {
        Class<?> textUtils = Reflect.loadClass(cl, CLS_TEXT_UTILS);
        Class<?> structurable = Reflect.loadClass(cl, CLS_STRUCTURABLE);
        if (textUtils == null) return;

        Method target = null;
        for (Method m : textUtils.getDeclaredMethods()) {
            if (!m.getName().startsWith("toSpannable") || m.getName().contains("$")) continue;
            Class<?>[] ps = m.getParameterTypes();
            if (ps.length < 4) continue;
            if (structurable != null && !(ps[0].isAssignableFrom(structurable) || structurable.isAssignableFrom(ps[0]))) {
                continue;
            }
            target = m;
            break;
        }
        if (target == null) return;
        target.setAccessible(true);

        out.add(module.hook(target)
                .setId("dct.toSpannable")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object source = chain.getArg(0);
                    Object[] args = chain.getArgs().toArray();
                    try {
                        String key = HookBridge.get().resolveMessageId(source);
                        if (key != null) {
                            HookBridge.get().rememberContent(key, source);
                            StateStore.Entry entry = StateStore.get().peek(key);
                            if (entry == null) {
                                HookBridge.get().onMessageBound(null, key, source);
                                entry = StateStore.get().peek(key);
                            }
                            String display = HookBridge.get().displayText(entry);
                            if (display != null) {
                                Object replaced = StructurableTextFactory.forTranslation(source, display);
                                if (replaced != null) args[0] = replaced;
                            }
                        }
                    } catch (Throwable ignored) {
                        args[0] = source;
                    }
                    Object result = chain.proceed(args);
                    try {
                        return ChipInjector.inject(source, result, chain.getArg(1), cl);
                    } catch (Throwable ignored) {
                        return result;
                    }
                }));
    }

    private static void installReply(XposedModule module, ClassLoader cl, List<XposedInterface.HookHandle> out) {
        Class<?> preview = Reflect.loadClass(cl, CLS_REPLY_PREVIEW);
        if (preview == null) return;
        Method configure = Reflect.findMethod(preview, "configureReply", 3);
        if (configure == null) return;

        out.add(module.hook(configure)
                .setId("dct.configureReply")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    try {
                        replyPre(chain);
                    } catch (Throwable ignored) {
                    }
                    Object result = chain.proceed();
                    try {
                        if (HookBridge.get().config().replies) replyPost(chain, configure);
                    } catch (Throwable ignored) {
                    }
                    return result;
                }));
    }

    private static void replyPre(XposedInterface.Chain chain) {
        Object arg = chain.getArg(0);
        if (arg == null || !Reflect.isInstanceOfName(arg,
                "com.discord.chat.bridge.referencedmessage.LoadedReferencedMessage")) {
            return;
        }
        Object message = Reflect.call(Reflect.findMethod(arg.getClass(), "getMessage", 0), arg);
        if (message == null) return;
        String id = Reflect.callString(message, "getId");
        if (!HookBridge.looksLikeSnowflake(id)) return;
        HookBridge.get().rememberContent(id,
                Reflect.call(Reflect.findMethod(message.getClass(), "getContent", 0), message));
        View replyText = replyTextViewOf(chain.getThisObject());
        if (replyText != null) HookBridge.get().bindView(replyText, id);
    }

    private static void replyPost(XposedInterface.Chain chain, Method method) {
        Object self = chain.getThisObject();
        if (self == null) return;
        View replyText = replyTextViewOf(self);
        if (replyText == null) return;
        String key = HookBridge.get().messageIdOf(replyText);
        if (key == null) return;
        RerenderRegistry.register(key, replyText, self, method, chain.getArgs().toArray());
    }

    private static View replyTextViewOf(Object preview) {
        Object binding = Reflect.getField(preview, "binding");
        if (binding == null) return null;
        return asView(Reflect.getField(binding, "replyText"));
    }

    private static View asView(Object o) {
        return o instanceof View ? (View) o : null;
    }
}
