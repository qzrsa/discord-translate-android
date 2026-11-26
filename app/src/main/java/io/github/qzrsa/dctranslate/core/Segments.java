package io.github.qzrsa.dctranslate.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 译文校验：清理模型偶尔带出的分段标记，并做长度合理性检查。 */
public final class Segments {

    private static final Pattern OPEN = Pattern.compile("<s\\s*(\\d+)\\s*>");
    private static final Pattern STRAY = Pattern.compile("</?s\\s*\\d");
    private static final Pattern PLACEHOLDER_RUN = Pattern.compile("X{4,}");

    private Segments() {
    }

    /** 去掉模型自造的分段包装 <s1>…</s1>，只保留内部文本。 */
    public static String strip(String s) {
        if (s == null || s.isEmpty()) return s == null ? "" : s;
        StringBuilder sb = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            Matcher m = OPEN.matcher(s);
            m.region(i, s.length());
            if (!m.find()) {
                sb.append(s, i, s.length());
                break;
            }
            sb.append(s, i, m.start());
            try {
                int id = Integer.parseInt(m.group(1));
                int after = m.end();
                int close = findClose(s, id, after);
                if (close < 0) {
                    i = after;
                } else {
                    sb.append(s, after, close);
                    i = skipClose(s, id, close);
                }
            } catch (NumberFormatException e) {
                i = m.end();
            }
        }
        return sb.toString();
    }

    private static int findClose(String s, int id, int from) {
        int idx = s.indexOf("</s" + id + ">", from);
        if (idx >= 0) return idx;
        Matcher m = Pattern.compile("</s\\s*" + id + "\\s*>").matcher(s);
        return m.find(from) ? m.start() : -1;
    }

    private static int skipClose(String s, int id, int at) {
        Matcher m = Pattern.compile("</s\\s*" + id + "\\s*>").matcher(s);
        m.region(at, s.length());
        return m.lookingAt() ? m.end() : at;
    }

    /** 返回 null 表示通过；否则是人工可读的不通过原因。 */
    public static String plainTextViolation(String translated, String source) {
        if (translated == null || translated.trim().isEmpty()) return "译文为空";
        if (STRAY.matcher(translated).find()) return "译文中残留分段标记";
        if (PLACEHOLDER_RUN.matcher(translated).find()) return "译文含模板占位符";
        int srcLen = source == null ? 0 : source.length();
        if (srcLen < 40) return null;
        int outLen = translated.length();
        // 英文→中文按字符算通常是原长的 30%~50%，句子啰嗦时能低到 25% 左右；
        // 只有低于 20% 才当成明显丢内容。
        if (outLen * 5 < srcLen) return "译文过短（" + outLen + "/" + srcLen + "），疑似丢内容";
        if (outLen > srcLen * 3) return "译文过长（" + outLen + "/" + srcLen + "），疑似复读";
        return null;
    }
}
