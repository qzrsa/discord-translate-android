package io.github.qzrsa.dctranslate.core;

import org.json.JSONArray;
import org.json.JSONObject;

/** 极简 JSON 路径取值，避免为一点解析引入额外依赖。 */
public final class JsonPath {

    private JsonPath() {
    }

    public static Object parse(String raw) {
        if (raw == null) return null;
        try {
            String t = raw.trim();
            if (t.startsWith("{")) return new JSONObject(t);
            if (t.startsWith("[")) return new JSONArray(t);
            return null;
        } catch (Throwable e) {
            return null;
        }
    }

    public static String extractString(String raw, String path) {
        Object cur = parse(raw);
        if (cur == null) return null;
        for (String seg : path.split("\\.")) {
            if (cur == null) return null;
            if (cur instanceof JSONObject) {
                cur = ((JSONObject) cur).opt(seg);
            } else if (cur instanceof JSONArray) {
                try {
                    cur = ((JSONArray) cur).opt(Integer.parseInt(seg));
                } catch (NumberFormatException e) {
                    return null;
                }
            } else {
                return null;
            }
        }
        return cur instanceof String ? (String) cur : null;
    }
}
