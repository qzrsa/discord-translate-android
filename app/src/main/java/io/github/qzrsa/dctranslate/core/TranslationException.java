package io.github.qzrsa.dctranslate.core;

/** 带分类的翻译异常：决定是否重试，以及给用户看什么文案。 */
public class TranslationException extends Exception {

    public enum Kind {
        CONFIG, NETWORK, TIMEOUT, HTTP, RATE_LIMIT, PARSE, EMPTY, CANCELLED, UNKNOWN
    }

    private final Kind kind;
    private final int httpStatus;
    private final int retryAfterSeconds;

    public TranslationException(Kind kind, String message) {
        this(kind, message, 0, 0, null);
    }

    public TranslationException(Kind kind, String message, Throwable cause) {
        this(kind, message, 0, 0, cause);
    }

    public TranslationException(Kind kind, String message, int httpStatus, Throwable cause) {
        this(kind, message, httpStatus, 0, cause);
    }

    public TranslationException(Kind kind, String message, int httpStatus, int retryAfterSeconds, Throwable cause) {
        super(message, cause);
        this.kind = kind;
        this.httpStatus = httpStatus;
        this.retryAfterSeconds = Math.max(0, retryAfterSeconds);
    }

    public Kind kind() {
        return kind;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public int retryAfterSeconds() {
        return retryAfterSeconds;
    }

    public boolean isRetryable() {
        switch (kind) {
            case RATE_LIMIT:
            case NETWORK:
            case TIMEOUT:
                return true;
            case HTTP:
                return httpStatus >= 500;
            default:
                return false;
        }
    }

    public String userMessage() {
        switch (kind) {
            case RATE_LIMIT:
                return "接口限流（429），稍后重试或降低并发";
            case HTTP:
                return "接口返回 " + httpStatus + (getMessage() == null ? "" : "（" + getMessage() + "）");
            case NETWORK:
                return "网络连接失败";
            case TIMEOUT:
                return "请求超时";
            case CONFIG:
                return "配置错误：" + getMessage();
            case PARSE:
                return "响应解析失败：" + getMessage();
            case EMPTY:
                return "接口返回空译文";
            case CANCELLED:
                return "已取消";
            default:
                return "翻译失败：" + getMessage();
        }
    }
}
