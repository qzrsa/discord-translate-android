package io.github.qzrsa.dctranslate.core;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/** 极简 HTTP 客户端：HttpURLConnection + 线程级取消 + 1 MiB 响应上限。 */
public final class Http {

    private static final int MAX_BYTES = 1024 * 1024;
    private static final ConcurrentHashMap<Thread, HttpURLConnection> ACTIVE = new ConcurrentHashMap<>();

    private final int timeoutMs;

    public static final class Response {
        public final int status;
        public final String body;
        public final int retryAfterSeconds;

        Response(int status, String body, int retryAfterSeconds) {
            this.status = status;
            this.body = body;
            this.retryAfterSeconds = retryAfterSeconds;
        }

        public boolean isSuccess() {
            return status >= 200 && status < 300;
        }
    }

    public static final class Headers {
        final List<String[]> pairs = new ArrayList<>();

        public Headers add(String name, String value) {
            if (name != null && !name.isEmpty() && value != null) pairs.add(new String[]{name, value});
            return this;
        }

        public String get(String name) {
            for (String[] p : pairs) {
                if (p[0].equalsIgnoreCase(name)) return p[1];
            }
            return null;
        }

        public static Headers parse(String raw) {
            Headers h = new Headers();
            if (raw == null) return h;
            for (String line : raw.split("\r?\n")) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#")) continue;
                int idx = t.indexOf(':');
                if (idx > 0) h.add(t.substring(0, idx).trim(), t.substring(idx + 1).trim());
            }
            return h;
        }
    }

    public Http(int timeoutMs) {
        this.timeoutMs = Math.max(1000, timeoutMs);
    }

    public static boolean cancelRequestOn(Thread thread) {
        if (thread == null) return false;
        HttpURLConnection c = ACTIVE.remove(thread);
        boolean disconnected = false;
        if (c != null) {
            try {
                c.disconnect();
                disconnected = true;
            } catch (Throwable ignored) {
            }
        }
        thread.interrupt();
        return disconnected;
    }

    public Response postJson(String url, String body, Headers headers, boolean stream) throws TranslationException {
        Thread self = Thread.currentThread();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            ACTIVE.put(self, conn);
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setDoOutput(true);
            conn.setUseCaches(false);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", stream ? "text/event-stream" : "application/json");
            if (headers != null) {
                for (String[] p : headers.pairs) conn.setRequestProperty(p[0], p[1]);
            }
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
                os.flush();
            }
            int status = conn.getResponseCode();
            InputStream in = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String text = stream ? readUntilDone(in) : readAll(in);
            return new Response(status, text, parseIntSafe(conn.getHeaderField("Retry-After")));
        } catch (SocketTimeoutException e) {
            throw new TranslationException(TranslationException.Kind.TIMEOUT,
                    "超时（" + timeoutMs + "ms，" + (e.getMessage() == null ? "未知阶段" : e.getMessage()) + "）", e);
        } catch (IOException e) {
            throw new TranslationException(TranslationException.Kind.NETWORK,
                    "网络错误：" + e.getClass().getSimpleName(), e);
        } catch (Throwable t) {
            throw new TranslationException(TranslationException.Kind.UNKNOWN,
                    "请求失败：" + t.getClass().getSimpleName(), t);
        } finally {
            if (conn != null) {
                ACTIVE.remove(self, conn);
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return null;
        try (InputStream stream = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = stream.read(buf)) > 0) {
                total += n;
                if (total > MAX_BYTES) throw new IOException("响应超过 1 MiB 上限");
                out.write(buf, 0, n);
            }
            return out.toString("UTF-8");
        }
    }

    private static String readUntilDone(InputStream in) throws IOException {
        if (in == null) return null;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            do {
                line = reader.readLine();
                if (line == null) break;
                sb.append(line).append('\n');
                if (sb.length() > MAX_BYTES) throw new IOException("响应超过 1 MiB 上限");
            } while (!"data: [DONE]".equals(line.trim()));
            return sb.toString();
        }
    }

    private static int parseIntSafe(String v) {
        if (v == null) return 0;
        try {
            return Integer.parseInt(v.trim());
        } catch (Throwable t) {
            return 0;
        }
    }
}
