package io.github.qzrsa.dctranslate.hooks;

import android.content.Context;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.view.View;

import io.github.qzrsa.dctranslate.core.StateStore;
import io.github.qzrsa.dctranslate.core.TextExtractor;

/**
 * 把胶囊塞进 Discord 已经生成好的 Spannable 末尾。
 *
 * <p>时机：toSpannable 返回之后，这样胶囊不会被 Discord 自己的 span 处理覆盖。</p>
 */
public final class ChipInjector {

    private static final String CLICK_LEAD = "\ufeff";
    private static final String PLACEHOLDER = "\u00a0";
    private static final String LEADING_GAP = "\u2009";
    private static final ThreadLocal<View> CURRENT_HOST = new ThreadLocal<>();

    private ChipInjector() {
    }

    static void enterHost(View view) {
        if (view != null) CURRENT_HOST.set(view);
    }

    static void exitHost() {
        CURRENT_HOST.remove();
    }

    public static Object inject(Object source, Object spannable, Object context, ClassLoader cl) {
        try {
            View host = CURRENT_HOST.get();
            if (host == null || !(spannable instanceof SpannableStringBuilder) || !(context instanceof Context)) {
                return spannable;
            }
            if (Config_Holder.chipOff()) return spannable;

            String key = HookBridge.get().resolveMessageId(source);
            if (key == null) key = HookBridge.get().resolveIconOnlyKey(source);
            if (key == null) return spannable;

            StateStore.Entry entry = StateStore.get().peek(key);
            if (entry == null || entry.status == StateStore.Status.IDLE) return spannable;

            TextExtractor.Result extracted = TextExtractor.extract(source);
            if (extracted == null || extracted.textNodeCount == 0) return spannable;

            SpannableStringBuilder ssb = (SpannableStringBuilder) spannable;
            if (ssb.length() == 0 || ssb.getSpans(0, ssb.length(), ChipSpan.class).length > 0) return ssb;

            float density = ((Context) context).getResources().getDisplayMetrics().density;
            ChipSpan chip = ChipSpan.create(entry.status.name(), entry.showingOriginal, density);
            if (chip == null) return ssb;

            ssb.append(LEADING_GAP);
            int start = ssb.length();
            ssb.append(CLICK_LEAD).append(PLACEHOLDER);
            int end = ssb.length();
            ssb.setSpan(chip, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);

            Object click = ClickSpanFactory.create(cl, key);
            if (click != null) {
                ssb.setSpan(click, start > 0 ? start - 1 : start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            return ssb;
        } catch (Throwable t) {
            return spannable;
        }
    }

    /** 单独抽出来，方便在宿主进程里判断胶囊样式。 */
    private static final class Config_Holder {
        static boolean chipOff() {
            return "off".equals(HookBridge.get().config().chipStyle);
        }
    }
}
