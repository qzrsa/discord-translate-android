package io.github.qzrsa.dctranslate.translate;

import java.util.Locale;

import io.github.qzrsa.dctranslate.core.Config;
import io.github.qzrsa.dctranslate.core.Http;
import io.github.qzrsa.dctranslate.core.Protocols;
import io.github.qzrsa.dctranslate.core.Scheduler;
import io.github.qzrsa.dctranslate.core.Segments;
import io.github.qzrsa.dctranslate.core.TranslationException;

/** 把 HTTP + 协议适配包装成调度器可用的翻译引擎。 */
public final class JsonApiEngine implements Scheduler.Engine {

    private final Config.Snapshot cfg;
    private final Http http;

    public JsonApiEngine(Config.Snapshot cfg) {
        this.cfg = cfg;
        this.http = new Http(cfg.timeoutMs);
    }

    @Override
    public String translate(String text) throws Exception {
        if (text == null || text.trim().isEmpty()) {
            throw new TranslationException(TranslationException.Kind.EMPTY, "原文为空");
        }
        validate(cfg);
        String once = requestOnce(text);
        String violation = Segments.plainTextViolation(once, text);
        if (violation != null) {
            throw new TranslationException(TranslationException.Kind.PARSE, "译文未通过完整性校验：" + violation);
        }
        return once;
    }

    private String requestOnce(String text) throws Exception {
        String body = Protocols.requestBody(cfg.protocol, text, cfg.resolvedPrompt(), cfg.model);
        Http.Headers headers = headers();
        if (Thread.currentThread().isInterrupted()) {
            throw new TranslationException(TranslationException.Kind.CANCELLED, "任务已取消");
        }
        Http.Response response = http.postJson(
                Protocols.endpoint(cfg.protocol, cfg.apiUrl),
                body,
                headers,
                !Config.PROTOCOL_RESPONSES.equals(cfg.protocol));
        if (!response.isSuccess()) throw classify(response);
        String translated = Protocols.extractTranslation(cfg.protocol, response.body);
        if (translated == null || translated.trim().isEmpty()) {
            throw new TranslationException(TranslationException.Kind.EMPTY, "提取到的译文为空");
        }
        return translated.trim();
    }

    private Http.Headers headers() {
        Http.Headers headers = Http.Headers.parse(cfg.extraHeaders);
        boolean anthropic = Config.PROTOCOL_ANTHROPIC.equals(cfg.protocol);
        String key = cfg.apiKey == null ? "" : cfg.apiKey.trim();
        if (!key.isEmpty()) {
            if (anthropic) {
                if (headers.get("x-api-key") == null) headers.add("x-api-key", key);
            } else if (headers.get("Authorization") == null) {
                headers.add("Authorization", "Bearer " + key);
            }
        }
        if (anthropic && headers.get("anthropic-version") == null) {
            headers.add("anthropic-version", "2023-06-01");
        }
        return headers;
    }

    public static void validate(Config.Snapshot cfg) throws TranslationException {
        if (cfg.apiUrl == null || cfg.apiUrl.trim().isEmpty()) {
            throw new TranslationException(TranslationException.Kind.CONFIG, "API 地址未填写");
        }
        String lower = cfg.apiUrl.trim().toLowerCase(Locale.US);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            throw new TranslationException(TranslationException.Kind.CONFIG, "API 地址必须以 http:// 或 https:// 开头");
        }
        if (cfg.model == null || cfg.model.trim().isEmpty()) {
            throw new TranslationException(TranslationException.Kind.CONFIG, "模型名未填写");
        }
    }

    private static TranslationException classify(Http.Response response) {
        int status = response.status;
        if (status == 429) {
            return new TranslationException(TranslationException.Kind.RATE_LIMIT, "限流", status,
                    response.retryAfterSeconds, null);
        }
        if (status == 401 || status == 403) {
            return new TranslationException(TranslationException.Kind.HTTP, "认证失败，请检查密钥", status, null);
        }
        if (status >= 500) {
            return new TranslationException(TranslationException.Kind.HTTP, "服务端错误", status, null);
        }
        return new TranslationException(TranslationException.Kind.HTTP, "请求失败", status, null);
    }
}
