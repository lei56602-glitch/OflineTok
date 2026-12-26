package com.quickjs;

import java.net.URI;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Collections;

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
        this.sources = Collections.unmodifiableMap(new LinkedHashMap<>(sources));
    }

    @Override protected String getModuleScript(String moduleName) {
        // Native QuickJS treats null as a missing module. Never throw an
        // unchecked Java exception across the JNI module-loader callback.
        return sources.get(moduleName);
    }

    @Override protected String convertModuleName(String base, String name) {
        if (name == null || name.isEmpty()) return null;
        if ("catvod".equals(name)) return sources.containsKey(name)?name:null;
        if (base == null || base.isEmpty()) return null;
        try {
            String normalized = URI.create(base).resolve(name).normalize().toString();
            // The prepared map is the only allowed module graph.
            return sources.containsKey(normalized)?normalized:null;
        } catch (IllegalArgumentException bad) {
            return null;
        }
    }
}
