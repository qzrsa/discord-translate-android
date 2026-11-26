package io.github.qzrsa.dctranslate.hooks;

import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.qzrsa.dctranslate.core.Reflect;
import io.github.qzrsa.dctranslate.core.StateStore;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** 投票（Poll）组件的翻译：问题与各选项分别作为独立可翻译单元。 */
public final class PollHooks {

    private static final String CLS_POLL_ACCESSORY =
            "com.discord.chat.presentation.message.messagepart.PollMessageAccessory";
    private static final String CLS_POLL_HOLDER =
            "com.discord.chat.presentation.message.viewholder.PollViewHolder";
    private static final int POLL_BIND_PARAMS = 4;
    private static final int MAX_ANSWERS = 25;

    private PollHooks() {
    }

    public static List<XposedInterface.HookHandle> install(XposedModule module, ClassLoader cl) {
        List<XposedInterface.HookHandle> out = new ArrayList<>(1);
        if (!HookBridge.get().config().polls) return out;
        Class<?> holder = Reflect.loadClass(cl, CLS_POLL_HOLDER);
        Class<?> accessory = Reflect.loadClass(cl, CLS_POLL_ACCESSORY);
        if (holder == null || accessory == null) return out;
        Method bind = Reflect.findMethodAt(holder, "bind", POLL_BIND_PARAMS, 0, accessory);
        if (bind == null) return out;

        out.add(module.hook(bind)
                .setId("dct.pollBind")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object original = chain.getArg(0);
                    if (!HookBridge.get().isRerendering()) {
                        try {
                            registerPollTexts(chain, bind);
                        } catch (Throwable ignored) {
                        }
                    }
                    Object[] args = chain.getArgs().toArray();
                    try {
                        args[0] = translateAccessory(original);
                    } catch (Throwable ignored) {
                    }
                    Object result = chain.proceed(args);
                    try {
                        attachQuestionChip(original, asView(Reflect.getField(chain.getThisObject(), "itemView")));
                    } catch (Throwable ignored) {
                    }
                    return result;
                }));
        return out;
    }

    private static void registerPollTexts(XposedInterface.Chain chain, Method method) {
        Object accessory = chain.getArg(0);
        if (accessory == null) return;
        String messageId = Reflect.callString(accessory, "getMessageId");
        if (!HookBridge.looksLikeSnowflake(messageId)) return;

        View itemView = asView(Reflect.getField(chain.getThisObject(), "itemView"));
        Object self = chain.getThisObject();
        Object[] args = chain.getArgs().toArray();

        Object data = Reflect.call(Reflect.findMethod(accessory.getClass(), "getData", 0), accessory);
        if (data != null) {
            Object question = Reflect.call(Reflect.findMethod(data.getClass(), "getQuestion", 0), data);
            registerText(itemView, messageId, mediaText(question), self, method, args);
        }
        Object answers = Reflect.call(Reflect.findMethod(accessory.getClass(), "getAnswers", 0), accessory);
        if (answers instanceof List) {
            int count = 0;
            for (Object answer : (List<?>) answers) {
                if (answer == null) continue;
                if (++count > MAX_ANSWERS) return;
                registerText(itemView, messageId, answerMediaText(answer), self, method, args);
            }
        }
    }

    private static String answerMediaText(Object answer) {
        return mediaText(Reflect.call(Reflect.findMethod(answer.getClass(), "getAnswer", 0), answer));
    }

    private static String mediaText(Object media) {
        if (media == null) return null;
        Object pollMedia = Reflect.call(Reflect.findMethod(media.getClass(), "getPollMedia", 0), media);
        Object target = pollMedia != null ? pollMedia : media;
        return Reflect.callString(target, "getText");
    }

    private static void registerText(View view, String messageId, String text, Object self,
                                     Method method, Object[] args) {
        if (text == null) return;
        String key = HookBridge.get().embedTextStateKey(messageId, text);
        Object primitive = StructurableTextFactory.primitive(text);
        if (key == null || primitive == null) return;
        if (view != null) HookBridge.get().bindView(view, key);
        RerenderRegistry.register(key, view, self, method, args);
        HookBridge.get().onMessageBound(view, key, primitive);
    }

    /** 把已翻译的问题/选项替换进新的 accessory。 */
    private static Object translateAccessory(Object accessory) {
        if (accessory == null) return accessory;
        String messageId = Reflect.callString(accessory, "getMessageId");
        if (messageId == null) return accessory;

        Object result = accessory;
        Object data = Reflect.call(Reflect.findMethod(accessory.getClass(), "getData", 0), accessory);
        if (data != null) {
            Object question = Reflect.call(Reflect.findMethod(data.getClass(), "getQuestion", 0), data);
            Object translatedQuestion = translateMedia(question, messageId);
            if (translatedQuestion != question) {
                Object newData = copyWithReplaced(data, question, translatedQuestion);
                Object newAccessory = newData == null ? null : copyWithReplaced(accessory, data, newData);
                if (newAccessory != null) result = newAccessory;
            }
        }

        Object answersObj = Reflect.call(Reflect.findMethod(accessory.getClass(), "getAnswers", 0), accessory);
        if (!(answersObj instanceof List)) return result;
        List<?> answers = (List<?>) answersObj;
        List<Object> replaced = null;
        int count = 0;
        for (int i = 0; i < answers.size() && count < MAX_ANSWERS; i++) {
            Object answer = answers.get(i);
            if (answer == null) continue;
            count++;
            Object translated = translateAnswer(answer, messageId);
            if (translated == answer) continue;
            if (replaced == null) replaced = new ArrayList<>(answers);
            replaced.set(i, translated);
        }
        if (replaced != null) {
            Object copied = copyWithReplaced(result, answers, replaced);
            if (copied != null) return copied;
        }
        return result;
    }

    private static Object translateAnswer(Object answer, String messageId) {
        // 结构：answer.getAnswer() -> 其 getPollMedia() -> 其 getText()
        Object answerInner = Reflect.call(Reflect.findMethod(answer.getClass(), "getAnswer", 0), answer);
        if (answerInner == null) return answer;
        Object pollMedia = Reflect.call(Reflect.findMethod(answerInner.getClass(), "getPollMedia", 0), answerInner);
        Object translated = translateMedia(pollMedia, messageId);
        if (translated == pollMedia) return answer;
        Object newInner = copyWithReplaced(answerInner, pollMedia, translated);
        if (newInner == null) return answer;
        Object newAnswer = copyWithReplaced(answer, answerInner, newInner);
        return newAnswer != null ? newAnswer : answer;
    }

    private static Object translateMedia(Object media, String messageId) {
        if (media == null) return null;
        String text = Reflect.callString(media, "getText");
        if (text == null) return media;
        String key = HookBridge.get().embedTextStateKey(messageId, text);
        StateStore.Entry entry = StateStore.get().peek(key);
        if (entry == null || entry.status != StateStore.Status.TRANSLATED
                || entry.showingOriginal || entry.translatedText == null) {
            return media;
        }
        String prefix = HookBridge.get().config().prefix;
        Object replaced = copyWithReplaced(media, text, (prefix == null ? "" : prefix) + entry.translatedText);
        return replaced != null ? replaced : media;
    }

    private static void attachQuestionChip(Object accessory, View itemView) {
        if (accessory == null || itemView == null) return;
        String messageId = Reflect.callString(accessory, "getMessageId");
        if (messageId == null) return;
        Object data = Reflect.call(Reflect.findMethod(accessory.getClass(), "getData", 0), accessory);
        if (data == null) return;
        Object question = Reflect.call(Reflect.findMethod(data.getClass(), "getQuestion", 0), data);
        String text = question == null ? null : Reflect.callString(question, "getText");
        if (text == null) return;
        String key = HookBridge.get().embedTextStateKey(messageId, text);
        StateStore.Entry entry = StateStore.get().peek(key);
        if (entry == null || entry.status == StateStore.Status.IDLE) return;

        TextView questionText = questionTextViewOf(itemView);
        if (questionText == null) return;
        CharSequence current = questionText.getText();
        if (current instanceof Spanned
                && ((Spanned) current).getSpans(0, current.length(), ChipSpan.class).length > 0) {
            return;
        }
        float density = questionText.getContext().getResources().getDisplayMetrics().density;
        ChipSpan chip = ChipSpan.create(entry.status.name(), entry.showingOriginal, density);
        if (chip == null) return;

        CharSequence base = current == null ? "" : current;
        SpannableStringBuilder ssb = new SpannableStringBuilder(base);
        ssb.append('\u2009');
        int start = ssb.length();
        ssb.append('\ufeff').append('\u00a0');
        ssb.setSpan(chip, start, ssb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        questionText.setText(ssb);
        questionText.setOnTouchListener(new ChipTouch(key));
    }

    private static TextView questionTextViewOf(View itemView) {
        Object binding = Reflect.getField(itemView, "binding");
        Object tv = binding == null ? null : Reflect.getField(binding, "questionText");
        return tv instanceof TextView ? (TextView) tv : null;
    }

    private static final class ChipTouch implements View.OnTouchListener {
        private final String key;

        ChipTouch(String key) {
            this.key = key;
        }

        @Override
        public boolean onTouch(View view, MotionEvent event) {
            if (!(view instanceof TextView)) return false;
            TextView tv = (TextView) view;
            int action = event.getAction();
            if (action == MotionEvent.ACTION_DOWN) return hitChip(tv, event);
            if (action == MotionEvent.ACTION_UP && hitChip(tv, event)) {
                HookBridge.get().onChipClicked(key);
                tv.performClick();
                return true;
            }
            return false;
        }

        private static boolean hitChip(TextView tv, MotionEvent event) {
            Layout layout = tv.getLayout();
            CharSequence text = tv.getText();
            if (layout == null || !(text instanceof Spanned)) return false;
            int line = layout.getLineForVertical((int) (event.getY() - tv.getTotalPaddingTop()) + tv.getScrollY());
            int offset = layout.getOffsetForHorizontal(line,
                    (event.getX() - tv.getTotalPaddingLeft()) + tv.getScrollX());
            return ((Spanned) text).getSpans(offset, offset, ChipSpan.class).length > 0;
        }
    }

    static Object copyWithReplaced(Object obj, Object oldPart, Object newPart) {
        if (obj == null) return null;
        Method copy = findPrefixMethod(obj.getClass(), "copy", 1);
        if (copy == null) return null;
        Class<?>[] types = copy.getParameterTypes();
        Object[] args = new Object[types.length];
        boolean replaced = false;
        for (int i = 0; i < types.length; i++) {
            Object component = component(obj, i + 1);
            if (!replaced && component == oldPart) {
                args[i] = newPart;
                replaced = true;
            } else {
                args[i] = component;
            }
        }
        return replaced ? Reflect.call(copy, obj, args) : null;
    }

    private static Method findPrefixMethod(Class<?> cls, String prefix, int minParams) {
        for (Method m : cls.getDeclaredMethods()) {
            if (m.getName().startsWith(prefix) && !m.getName().contains("$")
                    && m.getParameterCount() >= minParams) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static Object component(Object obj, int index) {
        Method fallback = null;
        for (Method m : obj.getClass().getDeclaredMethods()) {
            if (m.getParameterCount() != 0) continue;
            String name = m.getName();
            if (name.equals("component" + index)) {
                m.setAccessible(true);
                return Reflect.call(m, obj);
            }
            if (name.startsWith("component" + index + "-")) fallback = m;
        }
        if (fallback == null) return null;
        fallback.setAccessible(true);
        return Reflect.call(fallback, obj);
    }

    private static View asView(Object o) {
        return o instanceof View ? (View) o : null;
    }
}
