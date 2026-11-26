package io.github.qzrsa.dctranslate.core;

/** 是否需要翻译的判定：中文占比、字母密度、纯代码/纯链接一律跳过。 */
public final class EnglishDetector {

    /** 汉字占比超过这个值就认为已经是中文，不再翻译。 */
    private static final float MAX_HAN_RATIO = 0.2f;
    /** 至少要有这么多字母，才值得送去翻译（"ok"、"666" 之类直接忽略）。 */
    private static final int MIN_LETTERS = 4;
    private static final float MIN_LETTER_RATIO = 0.5f;
    /** 出现两个以上假名就当作日文，直接翻。 */
    private static final int MIN_KANA = 2;

    public static final class Verdict {
        public final boolean shouldTranslate;
        public final String reason;

        Verdict(boolean shouldTranslate, String reason) {
            this.shouldTranslate = shouldTranslate;
            this.reason = reason;
        }
    }

    private EnglishDetector() {
    }

    /** 汉字（含扩展 A）。 */
    private static boolean isHan(char c) {
        return (c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3400 && c <= 0x4DBF);
    }

    /** 平假名与片假名。 */
    private static boolean isKana(char c) {
        return (c >= 0x3040 && c <= 0x30FF);
    }

    private static boolean isLatinLetter(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
    }

    public static Verdict evaluate(String text, int textNodes, int opaqueNodes, boolean codeHeavy) {
        if (text == null || text.trim().isEmpty()) return new Verdict(false, "empty");
        if (codeHeavy) return new Verdict(false, "code-heavy");
        String s = text
                .replaceAll("https?://\\S+", " ")
                .replaceAll("`[^`]*`", " ")
                .replaceAll(":[A-Za-z0-9_]+:", " ");
        int visible = 0;
        int han = 0;
        int kana = 0;
        // 俄语、阿拉伯语、泰语、韩语等非拉丁文字：以前被当成"字母太少"直接跳过，
        // 结果这些消息永远不翻译。这里单独计数，让它们也能触发翻译。
        int otherLetters = 0;
        int latin = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) continue;
            visible++;
            if (isLatinLetter(c)) {
                latin++;
            } else if (isHan(c)) {
                han++;
            } else if (isKana(c)) {
                kana++;
            } else if (Character.isLetter(c)) {
                otherLetters++;
            }
        }
        if (visible == 0) return new Verdict(false, "no-visible-content");
        if (kana >= MIN_KANA) return translated(textNodes, opaqueNodes);
        if (han / (float) visible > MAX_HAN_RATIO) return new Verdict(false, "cjk-dominant");
        int letters = latin + otherLetters;
        if (letters < MIN_LETTERS) return new Verdict(false, "too-few-letters");
        if (letters / (float) visible < MIN_LETTER_RATIO) return new Verdict(false, "low-letter-ratio");
        return translated(textNodes, opaqueNodes);
    }

    private static Verdict translated(int textNodes, int opaqueNodes) {
        if (textNodes == 0) return new Verdict(false, "no-text-node");
        if (opaqueNodes > textNodes * 3) return new Verdict(false, "mostly-structure");
        return new Verdict(true, "letters");
    }
}
