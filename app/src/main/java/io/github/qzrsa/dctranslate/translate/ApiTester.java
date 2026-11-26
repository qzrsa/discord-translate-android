package io.github.qzrsa.dctranslate.translate;

import io.github.qzrsa.dctranslate.core.Config;
import io.github.qzrsa.dctranslate.core.TranslationException;

/** 设置页的"测试连接 / 测试翻译"后端。 */
public final class ApiTester {

    public static final String DEFAULT_TEST_TEXT = "Hello there!\nThis is a **quick** test of the translation API.";

    public static final class Result {
        public final boolean ok;
        public final String message;
        public final String translated;
        public final long elapsedMs;

        Result(boolean ok, String message, String translated, long elapsedMs) {
            this.ok = ok;
            this.message = message;
            this.translated = translated;
            this.elapsedMs = elapsedMs;
        }
    }

    private ApiTester() {
    }

    public static Result testConnection(Config.Snapshot cfg) {
        return translate(cfg, DEFAULT_TEST_TEXT);
    }

    public static Result translate(Config.Snapshot cfg, String text) {
        long start = System.currentTimeMillis();
        try {
            JsonApiEngine.validate(cfg);
            String out = new JsonApiEngine(cfg).translate(text);
            long cost = System.currentTimeMillis() - start;
            return new Result(true, "成功 · " + cost + " ms", out, cost);
        } catch (TranslationException e) {
            return new Result(false, e.userMessage(), null, System.currentTimeMillis() - start);
        } catch (Throwable t) {
            String msg = t.getClass().getSimpleName() + (t.getMessage() == null ? "" : "：" + t.getMessage());
            return new Result(false, "失败：" + msg, null, System.currentTimeMillis() - start);
        }
    }

    public static Result selfCheck(Config.Snapshot cfg) {
        long start = System.currentTimeMillis();
        try {
            JsonApiEngine.validate(cfg);
            long cost = System.currentTimeMillis() - start;
            return new Result(true, "配置检查通过 · " + cost + " ms", null, cost);
        } catch (TranslationException e) {
            return new Result(false, e.userMessage(), null, System.currentTimeMillis() - start);
        } catch (Throwable t) {
            return new Result(false, "配置检查失败：" + t.getClass().getSimpleName(),
                    null, System.currentTimeMillis() - start);
        }
    }
}
