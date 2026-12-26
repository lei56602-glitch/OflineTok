package com.oflinetok.runtime;

import java.util.Locale;
import java.util.regex.Pattern;
import okhttp3.HttpUrl;

/** A narrow, explicit script contract for the first embedded QuickJS engine stage. */
final class QuickJsScriptPolicy {
    static final int MAX_SOURCE_BYTES = 256 * 1024;
    private static final Pattern MODULE_SYNTAX = Pattern.compile("(?m)^\\s*(?:import|export)\\s", Pattern.CASE_INSENSITIVE);

    private QuickJsScriptPolicy() {}

    /** Only a remote, credential-free HTTPS JavaScript file may enter the JS interpreter. */
    static String url(String raw) {
        if (raw == null || raw.length() > 8192) throw new IllegalArgumentException("JS 站源地址无效");
        String value = raw.trim();
        HttpUrl parsed = HttpUrl.parse(value);
        if (parsed == null || !parsed.isHttps() || !parsed.username().isEmpty()
                || !parsed.password().isEmpty() || parsed.fragment() != null
                || value.indexOf('\\') >= 0 || value.chars().anyMatch(c -> c <= 32 || c == 127)) {
            throw new IllegalArgumentException("JS 站源仅允许无账号的 HTTPS 地址");
        }
        String path = parsed.encodedPath().toLowerCase(Locale.ROOT);
        if (!(path.endsWith(".js") || path.endsWith(".mjs"))) {
            throw new IllegalArgumentException("JS 站源必须指向 .js 或 .mjs 文件");
        }
        return parsed.toString();
    }

    static String text(String script) {
        if (script == null || script.isBlank() || script.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_SOURCE_BYTES
                || script.indexOf((char) 0) >= 0) {
            throw new IllegalArgumentException("JS 脚本为空或体积超限");
        }
        return script;
    }

    static boolean hasModuleSyntax(String script) {
        return script != null && MODULE_SYNTAX.matcher(script).find();
    }

    static String source(String script) {
        text(script);
        // Existing synchronous globalThis.spider path still excludes ESM.
        // ESM must pass the stricter offline module-graph policy separately.
        if (hasModuleSyntax(script)) {
            throw new IllegalArgumentException("模块脚本须通过 QuickJS ES 模块加载器");
        }
        return script;
    }
}
