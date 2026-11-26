package io.github.qzrsa.dctranslate.core;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 把 Discord 的富文本节点树（StructurableText）压成纯文本，并为每种样式打上 &lt;xN&gt; 标记，
 * 供模型保留样式位置；同时统计用于可译性判断的节点数。
 */
public final class TextExtractor {

    private static final int MAX_DEPTH = 12;
    private static final Pattern URL_LIKE =
            Pattern.compile("\\A(https?://|www\\.)\\S+\\z|\\A\\S+\\.[A-Za-z]{2,}(:\\d+)?(/\\S*)?\\z");

    public static final class Result {
        public final String text;
        public final int segmentCount;
        public final int textNodeCount;
        public final int opaqueNodeCount;
        public final boolean codeHeavy;

        Result(String text, int segmentCount, int textNodeCount, int opaqueNodeCount, boolean codeHeavy) {
            this.text = text;
            this.segmentCount = segmentCount;
            this.textNodeCount = textNodeCount;
            this.opaqueNodeCount = opaqueNodeCount;
            this.codeHeavy = codeHeavy;
        }
    }

    private TextExtractor() {
    }

    private static final Result EMPTY = new Result("", 0, 0, 0, false);

    public static boolean isUrlLike(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.isEmpty()) return false;
        return URL_LIKE.matcher(t).matches();
    }

    public static int leadingWhitespace(String s) {
        int i = 0;
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        return i;
    }

    public static int trailingWhitespaceStart(String s) {
        int i = s.length();
        while (i > 0 && Character.isWhitespace(s.charAt(i - 1))) i--;
        return i;
    }

    public static int countSegments(String s) {
        if (s == null) return 0;
        int from = leadingWhitespace(s);
        int to = trailingWhitespaceStart(s);
        if (from >= to) return 0;
        int count = 0;
        for (String chunk : BlankLines.split(s.substring(from, to)).chunks) {
            if (!BlankLines.isBlank(chunk) && !isUrlLike(chunk)) count++;
        }
        return count;
    }

    public static Result extract(Object structurableText) {
        if (structurableText == null) return null;
        String name = structurableText.getClass().getName();
        if (name.endsWith("PrimitiveStructurableText")) {
            String content = Reflect.callString(structurableText, "getContent");
            if (content == null) return EMPTY;
            boolean nonEmpty = !content.isEmpty();
            return new Result(content, nonEmpty ? 1 : 0, nonEmpty ? 1 : 0, 0, false);
        }
        if (!name.endsWith("AnnotatedStructurableText")) return null;
        Object content = Reflect.call(Reflect.findMethod(structurableText.getClass(), "getContent", 0), structurableText);
        if (!(content instanceof List)) return EMPTY;
        StringBuilder sb = new StringBuilder();
        int[] counters = new int[4]; // [0]=textNodes [1]=opaque [2]=codeBlocks [3]=segments
        walk((List<?>) content, sb, counters, 0, new int[1], false);
        return new Result(sb.toString(), counters[3], counters[0], counters[1], counters[2] > 0);
    }

    public static boolean isTextContainer(String simpleName) {
        switch (simpleName) {
            case "ParagraphContentNode":
            case "BlockQuoteContentNode":
            case "UnderlineContentNode":
            case "SpoilerContentNode":
            case "EmphasisContentNode":
            case "StrongContentNode":
            case "HeadingContentNode":
            case "StrikethroughContentNode":
            case "LHeadingContentNode":
            case "LinkContentNode":
            case "SubtextContentNode":
                return true;
            default:
                return false;
        }
    }

    public static boolean isInlineStyleContainer(String simpleName) {
        switch (simpleName) {
            case "UnderlineContentNode":
            case "SpoilerContentNode":
            case "EmphasisContentNode":
            case "StrongContentNode":
            case "StrikethroughContentNode":
                return true;
            default:
                return false;
        }
    }

    public static String nodeEmojiText(Object node) {
        String simpleName = node.getClass().getSimpleName();
        if (simpleName.endsWith("UnicodeEmojiContentNode")) {
            String v = Reflect.callString(node, "getContent");
            if (v == null || v.isEmpty()) v = Reflect.callString(node, "getSurrogate");
            return v == null || v.isEmpty() ? null : v;
        }
        if (simpleName.endsWith("CustomEmojiContentNode")) {
            String alt = Reflect.callString(node, "getAlt");
            return alt == null || alt.isEmpty() ? null : alt;
        }
        return null;
    }

    public static boolean linkDisplayIsUrl(Object linkNode) {
        return urlLinkDisplayText(linkNode) != null;
    }

    public static String urlLinkDisplayText(Object linkNode) {
        Object content = Reflect.call(Reflect.findMethod(linkNode.getClass(), "getContent", 0), linkNode);
        if (!(content instanceof List)) return null;
        StringBuilder sb = new StringBuilder();
        appendDescendantText((List<?>) content, sb, 0);
        String t = sb.toString().trim();
        return isUrlLike(t) ? t : null;
    }

    private static void appendDescendantText(List<?> list, StringBuilder sb, int depth) {
        if (list == null || depth > MAX_DEPTH) return;
        for (Object node : list) {
            if (node == null) continue;
            String simpleName = node.getClass().getSimpleName();
            if ("TextContentNode".equals(simpleName)) {
                String s = Reflect.callString(node, "getContent");
                if (s != null) sb.append(s);
            } else if (isTextContainer(simpleName)) {
                Object content = Reflect.call(Reflect.findMethod(node.getClass(), "getContent", 0), node);
                if (content instanceof List) appendDescendantText((List<?>) content, sb, depth + 1);
            }
        }
    }

    private static void walk(List<?> list, StringBuilder sb, int[] counters, int depth,
                             int[] styleSeq, boolean styled) {
        if (list == null || depth > MAX_DEPTH) return;
        for (Object node : list) {
            walkNode(node, sb, counters, depth, styleSeq, styled);
        }
    }

    private static void walkNode(Object node, StringBuilder sb, int[] counters, int depth,
                                 int[] styleSeq, boolean styled) {
        if (node == null || depth > MAX_DEPTH) return;
        String simpleName = node.getClass().getSimpleName();

        if (isTextContainer(simpleName)) {
            if ("LinkContentNode".equals(simpleName) && linkDisplayIsUrl(node)) {
                String url = urlLinkDisplayText(node);
                counters[1]++;
                sb.append(' ').append(url).append(' ');
                return;
            }
            Object content = Reflect.call(Reflect.findMethod(node.getClass(), "getContent", 0), node);
            if (content instanceof List) {
                walk((List<?>) content, sb, counters, depth + 1, styleSeq,
                        styled || isInlineStyleContainer(simpleName));
            }
            return;
        }

        switch (simpleName) {
            case "LineBreakContentNode":
            case "NewLineContentNode":
                sb.append('\n');
                return;
            case "InlineCodeContentNode":
                counters[1]++;
                sb.append(' ');
                return;
            case "CodeBlockContentNode":
                counters[2]++;
                sb.append('\n');
                return;
            case "BulletListContentNode": {
                Object items = Reflect.call(Reflect.findMethod(node.getClass(), "getItems", 0), node);
                if (items instanceof List) {
                    for (Object item : (List<?>) items) {
                        sb.append('\n').append("• ");
                        if (item instanceof List) {
                            walk((List<?>) item, sb, counters, depth + 1, styleSeq, styled);
                        } else {
                            walkNode(item, sb, counters, depth + 1, styleSeq, styled);
                        }
                    }
                }
                return;
            }
            case "TextContentNode": {
                String content = Reflect.callString(node, "getContent");
                if (content == null) return;
                counters[3] += countSegments(content);
                if (!styled || BlankLines.isBlank(content)) {
                    sb.append(content);
                    counters[0]++;
                    return;
                }
                counters[0]++;
                int from = leadingWhitespace(content);
                int to = trailingWhitespaceStart(content);
                sb.append(content, 0, from);
                BlankLines.Split split = BlankLines.split(content.substring(from, to));
                for (int i = 0; i < split.chunks.size(); i++) {
                    if (i > 0) sb.append(split.separators.get(i - 1));
                    String chunk = split.chunks.get(i);
                    if (BlankLines.isBlank(chunk) || isUrlLike(chunk)) {
                        sb.append(chunk);
                    } else {
                        styleSeq[0]++;
                        sb.append("<x").append(styleSeq[0]).append('>')
                                .append(chunk)
                                .append("</x").append(styleSeq[0]).append('>');
                    }
                }
                sb.append(content, to, content.length());
                return;
            }
            default: {
                String emoji = nodeEmojiText(node);
                counters[1]++;
                if (emoji != null) sb.append(' ').append(emoji).append(' ');
                else sb.append(' ');
            }
        }
    }
}
