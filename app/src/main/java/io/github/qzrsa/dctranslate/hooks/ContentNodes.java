package io.github.qzrsa.dctranslate.hooks;

import io.github.qzrsa.dctranslate.core.BlankLines;
import io.github.qzrsa.dctranslate.core.Reflect;
import io.github.qzrsa.dctranslate.core.Segments;
import io.github.qzrsa.dctranslate.core.TextExtractor;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 把纯文本译文"回填"进 Discord 的富文本节点树：
 * 按段落/样式标记对齐译文，再逐节点 copy 出新的节点树，保留原有的粗体、斜体、链接、列表、代码与表情。
 */
public final class ContentNodes {

    private static final String BULLET_LIST = "BulletListContentNode";
    private static final Set<String> CODE_NODES =
            new HashSet<>(Arrays.asList("InlineCodeContentNode", "CodeBlockContentNode"));
    private static final Set<String> BLANK_NODES =
            new HashSet<>(Arrays.asList("NewLineContentNode", "LineBreakContentNode"));
    private static final Pattern STYLE_TAG = Pattern.compile("</?x\\d+>");
    private static final Pattern LIST_MARKER = Pattern.compile("^\\s*(?:[-*+•◦·▪▫]\\s+|\\d+[.)]\\s+)");
    private static final int MAX_DEPTH = 12;

    private ContentNodes() {
    }

    public static boolean isAnnotated(Object o) {
        return o != null && o.getClass().getName().endsWith("AnnotatedStructurableText");
    }

    public static boolean isPrimitive(Object o) {
        return o != null && o.getClass().getName().endsWith("PrimitiveStructurableText");
    }

    public static List<?> listOf(Object structurableText) {
        if (!isAnnotated(structurableText)) return null;
        Object content = Reflect.call(
                Reflect.findMethod(structurableText.getClass(), "getContent", 0), structurableText);
        return content instanceof List ? (List<?>) content : null;
    }

    /** 返回重建后的节点列表；无法可靠对齐时返回 null，调用方应退回原样展示。 */
    public static List<Object> replaceText(List<?> nodes, String translated) {
        if (nodes == null || translated == null || translated.trim().isEmpty()) return null;
        int textNodes = countTextNodes(nodes, 0);
        if (textNodes == 0) return null;
        String normalized = Segments.strip(translated).replace("\r\n", "\n").replace('\r', '\n').trim();
        if (normalized.isEmpty()) return null;
        List<String> parts = alignTranslation(normalized, buildPlan(nodes));
        if (parts == null || parts.size() != textNodes) return null;

        Replacement replacement = new Replacement(parts);
        List<Object> rebuilt = new ArrayList<>(nodes.size());
        for (Object node : nodes) {
            rebuilt.add(rebuild(node, replacement, 0));
        }
        if (replacement.failed || replacement.next != textNodes) return null;
        return trimTrailingBlank(rebuilt, 0);
    }

    private static final class Replacement {
        final List<String> parts;
        int next;
        boolean failed;

        Replacement(List<String> parts) {
            this.parts = parts;
        }
    }

    private static int countTextNodes(List<?> list, int depth) {
        if (list == null || depth > MAX_DEPTH) return 0;
        int total = 0;
        for (Object node : list) {
            if (node == null) continue;
            if (node instanceof List) {
                total += countTextNodes((List<?>) node, depth + 1);
                continue;
            }
            String simpleName = node.getClass().getSimpleName();
            if ("TextContentNode".equals(simpleName)) {
                total += TextExtractor.countSegments(Reflect.callString(node, "getContent"));
            } else if (!CODE_NODES.contains(simpleName)
                    && (!"LinkContentNode".equals(simpleName) || !TextExtractor.linkDisplayIsUrl(node))) {
                List<?> children = childListOf(node, simpleName);
                if (children != null) total += countTextNodes(children, depth + 1);
            }
        }
        return total;
    }

    private static List<?> childListOf(Object node, String simpleName) {
        if (!BULLET_LIST.equals(simpleName) && !TextExtractor.isTextContainer(simpleName)) return null;
        Object content = Reflect.call(
                Reflect.findMethod(node.getClass(), BULLET_LIST.equals(simpleName) ? "getItems" : "getContent", 0), node);
        return content instanceof List ? (List<?>) content : null;
    }

    private static Object rebuild(Object node, Replacement replacement, int depth) {
        if (node == null || depth > MAX_DEPTH) return node;
        if (node instanceof List) {
            List<?> list = (List<?>) node;
            List<Object> out = new ArrayList<>(list.size());
            boolean changed = false;
            for (Object child : list) {
                Object rebuilt = rebuild(child, replacement, depth + 1);
                if (rebuilt != child) changed = true;
                out.add(rebuilt);
            }
            return changed ? out : node;
        }

        String simpleName = node.getClass().getSimpleName();
        if ("TextContentNode".equals(simpleName)) {
            String content = Reflect.callString(node, "getContent");
            int segments = TextExtractor.countSegments(content);
            if (content == null || segments == 0) return node;
            if (replacement.next + segments > replacement.parts.size()) {
                replacement.failed = true;
                return node;
            }
            int from = TextExtractor.leadingWhitespace(content);
            int to = TextExtractor.trailingWhitespaceStart(content);
            BlankLines.Split split = BlankLines.split(content.substring(from, to));
            StringBuilder sb = new StringBuilder();
            sb.append(content, 0, from);
            for (int i = 0; i < split.chunks.size(); i++) {
                if (i > 0) sb.append(split.separators.get(i - 1));
                String chunk = split.chunks.get(i);
                if (BlankLines.isBlank(chunk) || TextExtractor.isUrlLike(chunk)) {
                    sb.append(chunk);
                } else {
                    sb.append(replacement.parts.get(replacement.next));
                    replacement.next++;
                }
            }
            sb.append(content, to, content.length());
            Object created = createTextNode(node, sb.toString());
            if (created != null) return created;
            replacement.failed = true;
            return node;
        }

        if (CODE_NODES.contains(simpleName)) return node;
        if ("LinkContentNode".equals(simpleName) && TextExtractor.linkDisplayIsUrl(node)) return node;

        List<?> children = childListOf(node, simpleName);
        if (children == null) return node;
        List<Object> out = new ArrayList<>(children.size());
        boolean changed = false;
        for (Object child : children) {
            Object rebuilt = rebuild(child, replacement, depth + 1);
            if (rebuilt != child) changed = true;
            out.add(rebuilt != null ? rebuilt : child);
        }
        if (!changed) return node;
        Object copied = copyWith(node, out);
        if (copied != null) return copied;
        replacement.failed = true;
        return node;
    }

    private static Object createTextNode(Object template, String content) {
        try {
            Constructor<?> ctor = template.getClass().getDeclaredConstructor(String.class);
            ctor.setAccessible(true);
            return ctor.newInstance(content);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object copyWith(Object node, List<Object> children) {
        Method copy = findCopyMethod(node.getClass());
        if (copy == null) return null;
        Class<?>[] types = copy.getParameterTypes();
        Object[] args = new Object[types.length];
        int listIndex = -1;
        for (int i = 0; i < types.length; i++) {
            if (List.class.isAssignableFrom(types[i]) && listIndex < 0) {
                args[i] = children;
                listIndex = i;
            } else {
                args[i] = component(node, i + 1);
            }
        }
        if (listIndex < 0) return null;
        return Reflect.call(copy, node, args);
    }

    private static Method findCopyMethod(Class<?> cls) {
        for (Method m : cls.getDeclaredMethods()) {
            if ("copy".equals(m.getName()) && m.getParameterCount() > 0) {
                m.setAccessible(true);
                return m;
            }
        }
        return null;
    }

    private static Object component(Object node, int index) {
        return Reflect.call(Reflect.findMethod(node.getClass(), "component" + index, 0), node);
    }

    // ---------------- 对齐 ----------------

    static List<String> alignTranslation(String translated, AlignmentPlan plan) {
        if (plan.groupIds.isEmpty() || !anchorsMatch(translated, plan)) return null;
        if (plan.hasStyleMarkers()) {
            List<String> byMarkers = alignByStyleMarkers(translated, plan);
            if (byMarkers != null) return byMarkers;
            translated = STYLE_TAG.matcher(translated).replaceAll("");
        }
        return alignTokens(translated, plan);
    }

    private static List<String> alignByStyleMarkers(String text, AlignmentPlan plan) {
        List<String> parts = new ArrayList<>(Collections.nCopies(plan.groupIds.size(), ""));
        List<Integer> run = new ArrayList<>();
        int cursor = 0;
        for (PlanToken token : plan.tokens) {
            if (token.url != null) {
                int idx = text.indexOf(token.url, cursor);
                if (idx < 0 || !assignRun(text.substring(cursor, idx), run, parts, plan)) return null;
                run.clear();
                cursor = idx + token.url.length();
            } else if (token.styleId > 0) {
                String open = "<x" + token.styleId + ">";
                int start = text.indexOf(open, cursor);
                if (start < 0 || !assignRun(text.substring(cursor, start), run, parts, plan)) return null;
                run.clear();
                String close = "</x" + token.styleId + ">";
                int end = text.indexOf(close, start + open.length());
                if (end < 0) return null;
                String piece = text.substring(start + open.length(), end).trim();
                if (piece.isEmpty()) return null;
                if (token.segIndex < plan.listFlags.size() && Boolean.TRUE.equals(plan.listFlags.get(token.segIndex))) {
                    piece = stripListMarker(piece);
                }
                parts.set(token.segIndex, piece);
                cursor = end + close.length();
            } else {
                run.add(token.segIndex);
            }
        }
        if (!assignRun(text.substring(cursor), run, parts, plan)) return null;
        return parts;
    }

    private static boolean assignRun(String chunk, List<Integer> indices, List<String> parts, AlignmentPlan plan) {
        if (indices.isEmpty()) return chunk.trim().isEmpty();
        int from = indices.get(0);
        int to = indices.get(indices.size() - 1) + 1;
        List<String> aligned = alignSpanToParts(chunk, plan.groupIds.subList(from, to),
                plan.listFlagsIn(from, to), plan.unsafeIn(from, to));
        if (aligned == null) return false;
        for (int i = 0; i < aligned.size(); i++) {
            String v = aligned.get(i);
            if (v != null && !v.trim().isEmpty()) parts.set(indices.get(i), v);
        }
        return true;
    }

    private static void copySpan(List<String> src, List<String> dst, int offset) {
        for (int i = 0; i < src.size(); i++) {
            String v = src.get(i);
            if (v != null && !v.trim().isEmpty()) dst.set(offset + i, v);
        }
    }

    private static boolean anchorsMatch(String text, AlignmentPlan plan) {
        Map<String, Integer> counts = new HashMap<>();
        for (String url : plan.urls) counts.merge(url, 1, Integer::sum);
        for (String emoji : plan.emojiAnchors) counts.merge(emoji, 1, Integer::sum);
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (countOccurrences(text, e.getKey()) != e.getValue()) return false;
        }
        return true;
    }

    private static List<String> alignTokens(String text, AlignmentPlan plan) {
        if (plan.urls.isEmpty() && plan.emojiAnchors.isEmpty()) {
            return alignSpanToParts(text, plan.groupIds, plan.listFlags, plan.unsafe);
        }
        List<String> parts = new ArrayList<>(Collections.nCopies(plan.groupIds.size(), ""));
        int cursor = 0;
        int groupCursor = 0;
        int urlCursor = 0;
        int emojiCursor = 0;
        for (PlanToken token : plan.tokens) {
            if (token.url == null) continue;
            int idx = text.indexOf(token.url, cursor);
            if (idx < 0) return null;
            int segIndex;
            if (token.emoji) {
                segIndex = plan.emojiSegIndex.get(emojiCursor);
                emojiCursor++;
            } else {
                segIndex = plan.urlSegIndex.get(urlCursor);
                urlCursor++;
            }
            List<String> aligned = alignSpanToParts(text.substring(cursor, idx),
                    plan.groupIds.subList(groupCursor, segIndex),
                    plan.listFlagsIn(groupCursor, segIndex),
                    plan.unsafeIn(groupCursor, segIndex));
            if (aligned == null) return null;
            copySpan(aligned, parts, groupCursor);
            cursor = idx + token.url.length();
            groupCursor = segIndex;
        }
        List<String> tail = alignSpanToParts(text.substring(cursor),
                plan.groupIds.subList(groupCursor, plan.groupIds.size()),
                plan.listFlagsIn(groupCursor, plan.groupIds.size()),
                plan.unsafeIn(groupCursor, plan.groupIds.size()));
        if (tail == null) return null;
        copySpan(tail, parts, groupCursor);
        return parts;
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int from = 0;
        while (true) {
            int idx = text.indexOf(needle, from);
            if (idx < 0) return count;
            count++;
            from = idx + needle.length();
        }
    }

    static List<String> alignSpanToParts(String chunk, List<Integer> groups, BitSet unsafe) {
        return alignSpanToParts(chunk, groups, null, unsafe);
    }

    static List<String> alignSpanToParts(String chunk, List<Integer> groups, List<Boolean> listFlags, BitSet unsafe) {
        int size = groups.size();
        String trimmed = chunk.trim();
        if (size == 0) return trimmed.isEmpty() ? new ArrayList<>() : null;
        if (size == 1) {
            if (trimmed.isEmpty()) return null;
            List<String> one = new ArrayList<>(1);
            one.add(trimmed);
            return stripListMarkers(one, listFlags);
        }
        List<String> chunks = translatableChunks(chunk);
        if (chunks.size() == size) return stripListMarkers(chunks, listFlags);

        String[] lines = chunk.split("\n", -1);
        if (lines.length == size) {
            return stripListMarkers(new ArrayList<>(Arrays.asList(lines)), listFlags);
        }
        if (hasListSegment(listFlags)) {
            List<String> nonEmpty = new ArrayList<>(size);
            for (String line : lines) {
                if (!line.trim().isEmpty()) nonEmpty.add(line);
            }
            if (nonEmpty.size() == size) return stripListMarkers(nonEmpty, listFlags);
        }
        if (chunks.size() != distinctCount(groups) || !unsafe.isEmpty()) return null;

        List<String> out = new ArrayList<>(Collections.nCopies(size, ""));
        int last = -1;
        int ci = 0;
        for (int i = 0; i < size && ci < chunks.size(); i++) {
            int g = groups.get(i);
            if (g != last) {
                out.set(i, chunks.get(ci));
                last = g;
                ci++;
            }
        }
        return stripListMarkers(out, listFlags);
    }

    private static boolean hasListSegment(List<Boolean> flags) {
        if (flags == null) return false;
        for (Boolean b : flags) if (Boolean.TRUE.equals(b)) return true;
        return false;
    }

    private static List<String> stripListMarkers(List<String> values, List<Boolean> flags) {
        if (flags == null) return values;
        List<String> out = new ArrayList<>(values.size());
        for (int i = 0; i < values.size(); i++) {
            String v = values.get(i);
            if (i < flags.size() && Boolean.TRUE.equals(flags.get(i))) v = stripListMarker(v);
            out.add(v);
        }
        return out;
    }

    private static String stripListMarker(String s) {
        if (s == null || s.isEmpty()) return s;
        String replaced = LIST_MARKER.matcher(s).replaceFirst("");
        return replaced.trim().isEmpty() ? s : replaced;
    }

    private static int distinctCount(List<Integer> list) {
        return new HashSet<>(list).size();
    }

    private static List<String> translatableChunks(String text) {
        List<String> out = new ArrayList<>();
        for (String chunk : BlankLines.split(text).chunks) {
            String t = chunk.trim();
            if (!t.isEmpty() && !TextExtractor.isUrlLike(t)) out.add(t);
        }
        return out;
    }

    static final class AlignmentPlan {
        int styleMarkers;
        final List<Integer> groupIds = new ArrayList<>();
        final List<Boolean> listFlags = new ArrayList<>();
        final List<String> urls = new ArrayList<>();
        final List<Integer> urlSegIndex = new ArrayList<>();
        final List<String> emojiAnchors = new ArrayList<>();
        final List<Integer> emojiSegIndex = new ArrayList<>();
        final BitSet unsafe = new BitSet();
        final List<PlanToken> tokens = new ArrayList<>();

        boolean hasStyleMarkers() {
            return styleMarkers > 0;
        }

        BitSet unsafeIn(int from, int to) {
            BitSet out = new BitSet();
            for (int i = from; i < to; i++) {
                int g = groupIds.get(i);
                if (unsafe.get(g)) out.set(g);
            }
            return out;
        }

        List<Boolean> listFlagsIn(int from, int to) {
            return new ArrayList<>(listFlags.subList(from, to));
        }
    }

    static final class PlanToken {
        final String url;
        final int segIndex;
        final int styleId;
        final boolean emoji;

        PlanToken(String url, boolean emoji) {
            this.url = url;
            this.segIndex = -1;
            this.styleId = 0;
            this.emoji = emoji;
        }

        PlanToken(int segIndex, int styleId) {
            this.url = null;
            this.segIndex = segIndex;
            this.styleId = styleId;
            this.emoji = false;
        }
    }

    private static AlignmentPlan buildPlan(List<?> nodes) {
        PlanWalk walk = new PlanWalk();
        walkPlan(nodes, walk, 0, false);
        return walk.plan;
    }

    private static final class PlanWalk {
        final AlignmentPlan plan = new AlignmentPlan();
        final StringBuilder sep = new StringBuilder();
        final int[] styleSeq = new int[1];
        int group;
        int listLevel;
        boolean forceNewGroup;
    }

    private static void walkPlan(List<?> list, PlanWalk walk, int depth, boolean styled) {
        if (list == null || depth > MAX_DEPTH) return;
        for (Object node : list) {
            if (node == null) continue;
            if (node instanceof List) {
                walkPlan((List<?>) node, walk, depth + 1, styled);
                continue;
            }
            String simpleName = node.getClass().getSimpleName();

            if ("TextContentNode".equals(simpleName)) {
                String content = Reflect.callString(node, "getContent");
                if (content == null) continue;
                if (BlankLines.isBlank(content)) {
                    walk.sep.append(content);
                    continue;
                }
                int from = TextExtractor.leadingWhitespace(content);
                int to = TextExtractor.trailingWhitespaceStart(content);
                walk.sep.append(content, 0, from);
                BlankLines.Split split = BlankLines.split(content.substring(from, to));
                for (int i = 0; i < split.chunks.size(); i++) {
                    if (i > 0) walk.sep.append(split.separators.get(i - 1));
                    String chunk = split.chunks.get(i);
                    if (BlankLines.isBlank(chunk)) {
                        walk.sep.append(chunk);
                    } else if (TextExtractor.isUrlLike(chunk)) {
                        addUrlToken(walk, chunk.trim());
                        walk.sep.append(chunk);
                    } else {
                        int groupId = walk.plan.groupIds.size();
                        addSegment(walk);
                        int styleId = 0;
                        if (styled) {
                            walk.styleSeq[0]++;
                            styleId = walk.styleSeq[0];
                            walk.plan.styleMarkers++;
                        }
                        walk.plan.tokens.add(new PlanToken(groupId, styleId));
                    }
                }
                walk.sep.append(content, to, content.length());
                continue;
            }

            if (CODE_NODES.contains(simpleName)) {
                walk.sep.append("InlineCodeContentNode".equals(simpleName) ? ' ' : '\n');
                continue;
            }
            if ("LinkContentNode".equals(simpleName) && TextExtractor.linkDisplayIsUrl(node)) {
                addUrlToken(walk, TextExtractor.urlLinkDisplayText(node));
                walk.sep.append(' ');
                continue;
            }
            if (BLANK_NODES.contains(simpleName)) {
                walk.sep.append('\n');
                continue;
            }
            String emoji = TextExtractor.nodeEmojiText(node);
            if (emoji != null) {
                addEmojiToken(walk, emoji);
                walk.sep.append(' ').append(emoji).append(' ');
                continue;
            }
            List<?> children = childListOf(node, simpleName);
            if (children == null) {
                walk.sep.append(' ');
                continue;
            }
            if (BULLET_LIST.equals(simpleName)) {
                int before = walk.plan.groupIds.size();
                for (Object item : children) {
                    if (!walk.plan.groupIds.isEmpty()) walk.forceNewGroup = true;
                    walk.sep.append("\n• ");
                    walk.listLevel++;
                    if (item instanceof List) walkPlan((List<?>) item, walk, depth + 1, styled);
                    else if (item != null) walkPlan(Collections.singletonList(item), walk, depth + 1, styled);
                    walk.listLevel--;
                }
                if (walk.plan.groupIds.size() > before) walk.forceNewGroup = true;
            } else {
                walkPlan(children, walk, depth + 1, styled || TextExtractor.isInlineStyleContainer(simpleName));
            }
        }
    }

    private static void addEmojiToken(PlanWalk walk, String emoji) {
        walk.plan.emojiAnchors.add(emoji);
        walk.plan.emojiSegIndex.add(walk.plan.groupIds.size());
        walk.plan.tokens.add(new PlanToken(emoji, true));
    }

    private static void addUrlToken(PlanWalk walk, String url) {
        walk.plan.urls.add(url);
        walk.plan.urlSegIndex.add(walk.plan.groupIds.size());
        walk.plan.tokens.add(new PlanToken(url, false));
    }

    private static void addSegment(PlanWalk walk) {
        if (walk.forceNewGroup) {
            walk.group++;
            walk.forceNewGroup = false;
        } else if (!walk.plan.groupIds.isEmpty() && countNewlines(walk.sep) >= 2) {
            walk.group++;
        }
        walk.plan.groupIds.add(walk.group);
        walk.plan.listFlags.add(walk.listLevel > 0);
        walk.sep.setLength(0);
    }

    private static int countNewlines(CharSequence s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\n') n++;
        return n;
    }

    // ---------------- 尾部空行裁剪 ----------------

    private static List<Object> trimTrailingBlank(List<Object> nodes, int depth) {
        List<Object> out = new ArrayList<>(nodes);
        while (!out.isEmpty() && depth <= MAX_DEPTH) {
            Object last = out.get(out.size() - 1);
            if (last == null) {
                out.remove(out.size() - 1);
                continue;
            }
            String simpleName = last.getClass().getSimpleName();
            if (BLANK_NODES.contains(simpleName)) {
                out.remove(out.size() - 1);
                continue;
            }
            if ("TextContentNode".equals(simpleName)) {
                String content = Reflect.callString(last, "getContent");
                if (content != null && !content.trim().isEmpty()) break;
                out.remove(out.size() - 1);
                continue;
            }
            if (BULLET_LIST.equals(simpleName)) {
                Object items = Reflect.call(Reflect.findMethod(last.getClass(), "getItems", 0), last);
                if (!(items instanceof List)) break;
                List<?> itemList = (List<?>) items;
                List<Object> newItems = new ArrayList<>(itemList.size());
                boolean changed = false;
                boolean invalid = false;
                for (Object item : itemList) {
                    if (!(item instanceof List)) {
                        invalid = true;
                        break;
                    }
                    List<Object> copy = new ArrayList<>((List<?>) item);
                    List<Object> trimmed = trimTrailingBlank(copy, depth + 1);
                    if (trimmed.size() != copy.size()) changed = true;
                    newItems.add(trimmed);
                }
                if (invalid) break;
                while (!newItems.isEmpty() && ((List<?>) newItems.get(newItems.size() - 1)).isEmpty()) {
                    newItems.remove(newItems.size() - 1);
                    changed = true;
                }
                if (!changed) break;
                if (newItems.isEmpty()) {
                    out.remove(out.size() - 1);
                } else {
                    Object copied = copyWith(last, newItems);
                    if (copied == null) break;
                    out.set(out.size() - 1, copied);
                    return out;
                }
                continue;
            }
            if (!TextExtractor.isTextContainer(simpleName)) break;
            List<?> children = childListOf(last, simpleName);
            if (children == null) break;
            List<Object> copy = new ArrayList<>(children);
            List<Object> trimmed = trimTrailingBlank(copy, depth + 1);
            if (trimmed.size() == copy.size()) break;
            if (trimmed.isEmpty()) {
                out.remove(out.size() - 1);
            } else {
                Object copied = copyWith(last, trimmed);
                if (copied != null) out.set(out.size() - 1, copied);
            }
        }
        return out;
    }

    public static String describe(List<?> nodes) {
        if (nodes == null) return "<null>";
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < nodes.size(); i++) {
            if (i > 0) sb.append(", ");
            Object n = nodes.get(i);
            sb.append(n == null ? "null" : n.getClass().getSimpleName());
        }
        return sb.append(']').toString();
    }
}
