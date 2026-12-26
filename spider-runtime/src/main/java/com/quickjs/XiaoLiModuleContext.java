package com.quickjs;

import java.net.URI;
import java.util.Map;

/**
 * Native ES module context for Xiaoli's bounded module graph.
 *
 * QuickJS-Android's Module constructor is package-visible, so this adapter
 * intentionally lives in the same Java package. All source text is fetched
 * and vetted before entering the JNI module-loader callback.
 */
public final class XiaoLiModuleContext extends Module {
    private final Map<String, String> sources;

    public XiaoLiModuleContext(QuickJS runtime, Map<String, String> sources) {
        super(runtime, runtime.getNative()._createContext(runtime.runtimePtr));
        this.sources = Map.copyOf(sources);
    }

    @Override protected String getModuleScript(String moduleName) {
        String source = sources.get(moduleName);
        if (source == null) {
            throw new IllegalArgumentException("不允许加载未登记 JS 模块: " + moduleName);
        }
        return source;
    }

    @Override protected String convertModuleName(String base, String name) {
        if ("catvod".equals(name)) return name;
        if (name == null || name.isEmpty() || base == null || base.isEmpty()) return name;
        try {
            String normalized = URI.create(base).resolve(name).normalize().toString();
            // The prepared map is the allowlist; unknown remote modules fail closed.
            if (sources.containsKey(normalized)) return normalized;
            // Pass through for a readable error in getModuleScript.
            return normalized;
        } catch (IllegalArgumentException bad) {
            throw new IllegalArgumentException("JS 模块地址错误: " + name, bad);
        }
    }
}
