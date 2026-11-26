package io.github.qzrsa.dctranslate.core;

import java.util.ArrayList;
import java.util.List;

/** 空行分段：把文本切成"块 + 分隔符"，用于按段落对齐译文。 */
public final class BlankLines {

    public static final class Split {
        public final List<String> chunks;
        public final List<String> separators;

        Split(List<String> chunks, List<String> separators) {
            this.chunks = chunks;
            this.separators = separators;
        }

        public String join() {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < chunks.size(); i++) {
                if (i > 0) sb.append(separators.get(i - 1));
                sb.append(chunks.get(i));
            }
            return sb.toString();
        }
    }

    private BlankLines() {
    }

    public static boolean isBlank(String s) {
        if (s == null) return true;
        for (int i = 0; i < s.length(); i++) {
            if (!Character.isWhitespace(s.charAt(i))) return false;
        }
        return true;
    }

    public static Split split(String s) {
        List<String> chunks = new ArrayList<>();
        List<String> seps = new ArrayList<>();
        if (s == null || s.isEmpty()) {
            chunks.add(s == null ? "" : s);
            return new Split(chunks, seps);
        }
        int len = s.length();
        int i = 0;
        int start = 0;
        while (i < len) {
            if (Character.isWhitespace(s.charAt(i))) {
                int newlines = 0;
                int j = i;
                while (j < len && Character.isWhitespace(s.charAt(j))) {
                    if (s.charAt(j) == '\n') newlines++;
                    j++;
                }
                if (newlines >= 2) {
                    chunks.add(s.substring(start, i));
                    seps.add(s.substring(i, j));
                    start = j;
                }
                i = j;
            } else {
                i++;
            }
        }
        chunks.add(s.substring(start));
        return new Split(chunks, seps);
    }
}
