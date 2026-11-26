package io.github.qzrsa.dctranslate.hooks;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.style.ReplacementSpan;

/**
 * 行尾"译文胶囊"：一条消息翻译完成/进行中/失败时，在正文末尾绘制一个可点击的小药丸。
 *
 * <p>与原来的纯图标相比：文字语义明确（原文/译文/重试），实心底色在深色浅色主题下都清晰。</p>
 */
public final class ChipSpan extends ReplacementSpan {

    static final int COLOR_TRANSLATED_BG = 0xFF5865F2;
    static final int COLOR_ORIGINAL_BG = 0xFF4E5058;
    static final int COLOR_FAILED_BG = 0xFFED4245;
    static final int COLOR_TRANSLATING_BG = 0xFF7B83F5;
    static final int COLOR_TEXT = 0xFFFFFFFF;

    private final String label;
    private final int background;
    private final int foreground;
    private final float textSizePx;
    private final float padH;
    private final float heightPx;
    private final float gapPx;
    private final float radiusPx;

    private ChipSpan(String label, int background, float density) {
        this.label = label;
        this.background = background;
        this.foreground = COLOR_TEXT;
        this.textSizePx = 10.5f * density;
        this.padH = 7f * density;
        this.heightPx = 17f * density;
        this.gapPx = 5f * density;
        this.radiusPx = heightPx / 2f;
    }

    /** 按状态生成胶囊；返回 null 表示该状态不该显示胶囊。 */
    public static ChipSpan create(String status, boolean showingOriginal, float density) {
        if (status == null) return null;
        switch (status) {
            case "TRANSLATING":
                return new ChipSpan("翻译中", COLOR_TRANSLATING_BG, density);
            case "TRANSLATED":
                return showingOriginal
                        ? new ChipSpan("译文", COLOR_TRANSLATED_BG, density)
                        : new ChipSpan("原文", COLOR_ORIGINAL_BG, density);
            case "FAILED":
                return new ChipSpan("重试", COLOR_FAILED_BG, density);
            default:
                return null;
        }
    }

    @Override
    public int getSize(Paint paint, CharSequence text, int start, int end,
                       Paint.FontMetricsInt fm) {
        Paint p = new Paint(paint);
        p.setTextSize(textSizePx);
        float textWidth = p.measureText(label);
        int width = Math.round(gapPx + textWidth + padH * 2f);
        if (fm != null) {
            int half = Math.round(heightPx / 2f);
            int center = (fm.ascent + fm.descent) / 2;
            fm.ascent = Math.min(fm.ascent, center - half);
            fm.descent = Math.max(fm.descent, center + half);
            fm.top = Math.min(fm.top, fm.ascent - 1);
            fm.bottom = Math.max(fm.bottom, fm.descent + 1);
        }
        return width;
    }

    @Override
    public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top,
                     int y, int bottom, Paint paint) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(textSizePx);
        p.setTypeface(paint.getTypeface());
        float textWidth = p.measureText(label);

        float left = x + gapPx;
        float right = left + padH * 2f + textWidth;
        Paint.FontMetrics fm = p.getFontMetrics();
        float centerY = (top + bottom) / 2f;
        float chipTop = centerY - heightPx / 2f;
        float chipBottom = centerY + heightPx / 2f;

        p.setColor(background);
        p.setStyle(Paint.Style.FILL);
        RectF rect = new RectF(left, chipTop, right, chipBottom);
        canvas.drawRoundRect(rect, radiusPx, radiusPx, p);

        p.setColor(foreground);
        float textX = left + padH;
        float baseline = centerY - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(label, textX, baseline, p);
    }
}
