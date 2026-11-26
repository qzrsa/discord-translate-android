package io.github.qzrsa.dctranslate.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** 三种协议的请求体构造与响应解析。 */
public final class Protocols {

    public static final String WRAPPER_OPEN = "<translate>";
    public static final String WRAPPER_CLOSE = "</translate>";
    public static final String WRAPPER_RULE =
            "The text between the <translate> and </translate> tags is the source to translate. "
            + "Output ONLY the translated text: never include the tags, never output anything outside them.";

    private static final int ANTHROPIC_MAX_TOKENS = 8192;

    private Protocols() {
    }

    public static String endpoint(String protocol, String baseUrl) {
        if (baseUrl == null) return "";
        String base = baseUrl.trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.isEmpty()) return baseUrl;
        String suffix = Config.PROTOCOL_RESPONSES.equals(protocol) ? "/responses"
                : Config.PROTOCOL_ANTHROPIC.equals(protocol) ? "/messages"
                : "/chat/completions";
        // 用户经常直接粘贴完整接口地址，这里不再追加第二次
        if (base.endsWith(suffix)) return base;
        if (base.endsWith("/chat/completions") || base.endsWith("/responses") || base.endsWith("/messages")) {
            return base;
        }
        return base + suffix;
    }

    public static String requestBody(String protocol, String text, String systemPrompt, String model)
            throws TranslationException {
        String payload = WRAPPER_OPEN + (text == null ? "" : text) + WRAPPER_CLOSE;
        String system = (systemPrompt == null || systemPrompt.trim().isEmpty() ? "" : systemPrompt.trim() + "\n\n")
                + WRAPPER_RULE;
        try {
            JSONObject body = new JSONObject();
            body.put("model", model);
            if (Config.PROTOCOL_RESPONSES.equals(protocol)) {
                body.put("instructions", system);
                body.put("input", payload);
                body.put("temperature", 0);
            } else if (Config.PROTOCOL_ANTHROPIC.equals(protocol)) {
                body.put("system", system);
                JSONArray messages = new JSONArray();
                messages.put(new JSONObject().put("role", "user").put("content", payload));
                body.put("messages", messages);
                body.put("max_tokens", ANTHROPIC_MAX_TOKENS);
                body.put("temperature", 0);
                body.put("stream", true);
            } else {
                JSONArray messages = new JSONArray();
                messages.put(new JSONObject().put("role", "system").put("content", system));
                messages.put(new JSONObject().put("role", "user").put("content", payload));
                body.put("messages", messages);
                body.put("temperature", 0);
                body.put("stream", true);
            }
            return body.toString();
        } catch (JSONException e) {
            throw new TranslationException(TranslationException.Kind.CONFIG, "构造请求体失败：" + e.getMessage(), e);
        }
    }

    public static String extractTranslation(String protocol, String body) throws TranslationException {
        String text;
        if (Config.PROTOCOL_ANTHROPIC.equals(protocol)) {
            text = extractAnthropic(body);
        } else if (Config.PROTOCOL_RESPONSES.equals(protocol)) {
            text = extractResponses(body);
        } else if (body != null && body.trim().startsWith("data:")) {
            text = extractStreamedChat(body);
        } else {
            text = JsonPath.extractString(body, "choices.0.message.content");
        }
        return unwrap(text);
    }

    private static String unwrap(String text) throws TranslationException {
        if (text == null) return null;
        String t = stripThinking(text);
        if (t.startsWith(WRAPPER_OPEN) && t.endsWith(WRAPPER_CLOSE)
                && t.length() >= WRAPPER_OPEN.length() + WRAPPER_CLOSE.length()) {
            t = t.substring(WRAPPER_OPEN.length(), t.length() - WRAPPER_CLOSE.length()).trim();
        }
        if (t.contains(WRAPPER_OPEN) || t.contains(WRAPPER_CLOSE)) {
            throw new TranslationException(TranslationException.Kind.PARSE, "译文残留包装标签");
        }
        return t;
    }

    /**
     * 去掉推理模型漏到正文里的思考片段。
     *
     * <p>DeepSeek-V4 这类模型偶尔会把 {@code </think>} 直接写进 content，甚至把整段
     * 推理过程放在前面；这里只保留最后一个结束标签之后的内容。</p>
     */
    private static String stripThinking(String raw) {
        String t = raw.trim();
        int idx = t.lastIndexOf("</think");
        if (idx >= 0) {
            int close = t.indexOf('>', idx);
            if (close > 0 && close + 1 < t.length()) t = t.substring(close + 1).trim();
        }
        // 还残留的开闭标签一律抹掉
        t = t.replaceAll("(?is)</?think[^>]{0,40}>", "").trim();
        return t;
    }

    private static String extractStreamedChat(String raw) throws TranslationException {
        StringBuilder sb = new StringBuilder();
        try {
            String finish = null;
            boolean done = false;
            for (String line : raw.split("\n", -1)) {
                String t = line.trim();
                if (!t.startsWith("data:")) continue;
                String payload = t.substring(5).trim();
                if (payload.isEmpty()) continue;
                if ("[DONE]".equals(payload)) {
                    done = true;
                    continue;
                }
                JSONArray choices = new JSONObject(payload).optJSONArray("choices");
                if (choices == null || choices.length() == 0) continue;
                JSONObject choice = choices.optJSONObject(0);
                if (choice == null) continue;
                Object reason = choice.opt("finish_reason");
                if (reason != null && reason != JSONObject.NULL && !reason.toString().isEmpty()) {
                    finish = reason.toString();
                }
                JSONObject delta = choice.optJSONObject("delta");
                if (delta != null && !delta.isNull("content")) {
                    String piece = delta.optString("content", "");
                    if (!piece.isEmpty()) sb.append(piece);
                }
            }
            if (finish != null && !"stop".equals(finish)) {
                throw new TranslationException(TranslationException.Kind.PARSE,
                        "生成被截断（finish_reason=" + finish + "）");
            }
            if (!done && finish == null) {
                throw new TranslationException(TranslationException.Kind.PARSE, "流式响应不完整：缺少结束帧");
            }
            return sb.toString();
        } catch (JSONException e) {
            throw new TranslationException(TranslationException.Kind.PARSE, "流式帧不是合法 JSON：" + e.getMessage(), e);
        }
    }

    private static String extractAnthropic(String raw) throws TranslationException {
        if (raw != null) {
            String t = raw.trim();
            if (t.startsWith("data:") || t.startsWith("event:")) return extractStreamedAnthropic(raw);
        }
        Object parsed = JsonPath.parse(raw);
        if (!(parsed instanceof JSONObject)) {
            throw new TranslationException(TranslationException.Kind.PARSE, "Messages 响应不是 JSON 对象");
        }
        JSONObject obj = (JSONObject) parsed;
        JSONArray content = obj.optJSONArray("content");
        if (content == null) {
            throw new TranslationException(TranslationException.Kind.PARSE, "Messages 响应缺少 content");
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.optJSONObject(i);
            if (block != null && "text".equals(block.optString("type"))) sb.append(block.optString("text"));
        }
        Object stop = obj.opt("stop_reason");
        if ("max_tokens".equals(stop == null ? null : stop.toString())) {
            throw new TranslationException(TranslationException.Kind.PARSE, "生成被截断（max_tokens）");
        }
        return sb.toString();
    }

    private static String extractStreamedAnthropic(String raw) throws TranslationException {
        StringBuilder sb = new StringBuilder();
        try {
            String stop = null;
            boolean done = false;
            for (String line : raw.split("\n", -1)) {
                String t = line.trim();
                if (!t.startsWith("data:")) continue;
                String payload = t.substring(5).trim();
                if (payload.isEmpty()) continue;
                JSONObject obj = new JSONObject(payload);
                String type = obj.optString("type");
                if ("message_stop".equals(type)) {
                    done = true;
                } else if ("content_block_delta".equals(type)) {
                    JSONObject delta = obj.optJSONObject("delta");
                    if (delta != null && !delta.isNull("text")) {
                        String piece = delta.optString("text", "");
                        if (!piece.isEmpty()) sb.append(piece);
                    }
                } else if ("message_delta".equals(type)) {
                    JSONObject delta = obj.optJSONObject("delta");
                    Object reason = delta == null ? null : delta.opt("stop_reason");
                    if (reason != null && reason != JSONObject.NULL && !reason.toString().isEmpty()) {
                        stop = reason.toString();
                    }
                }
            }
            if (stop != null && !"end_turn".equals(stop) && !"stop_sequence".equals(stop)) {
                throw new TranslationException(TranslationException.Kind.PARSE, "生成被截断（stop_reason=" + stop + "）");
            }
            if (!done && stop == null) {
                throw new TranslationException(TranslationException.Kind.PARSE, "流式响应不完整：缺少结束事件");
            }
            return sb.toString();
        } catch (JSONException e) {
            throw new TranslationException(TranslationException.Kind.PARSE, "流式帧不是合法 JSON：" + e.getMessage(), e);
        }
    }

    private static String extractResponses(String raw) throws TranslationException {
        Object parsed = JsonPath.parse(raw);
        if (!(parsed instanceof JSONObject)) {
            throw new TranslationException(TranslationException.Kind.PARSE, "Responses 响应不是 JSON 对象");
        }
        JSONArray output = ((JSONObject) parsed).optJSONArray("output");
        if (output == null) {
            throw new TranslationException(TranslationException.Kind.PARSE, "Responses 响应缺少 output");
        }
        String fallback = null;
        for (int i = 0; i < output.length(); i++) {
            JSONObject item = output.optJSONObject(i);
            if (item == null || !"message".equals(item.optString("type"))) continue;
            JSONArray content = item.optJSONArray("content");
            if (content == null) continue;
            for (int j = 0; j < content.length(); j++) {
                JSONObject part = content.optJSONObject(j);
                if (part == null || !"output_text".equals(part.optString("type"))) continue;
                String text = part.optString("text");
                if (!text.trim().isEmpty()) return text;
                if (fallback == null) fallback = text;
            }
        }
        if (fallback != null) return fallback;
        throw new TranslationException(TranslationException.Kind.PARSE, "Responses 响应中没有 output_text");
    }
}
