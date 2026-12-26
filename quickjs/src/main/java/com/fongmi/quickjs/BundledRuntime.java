package com.fongmi.quickjs;

import com.github.catvod.Runtime;
import com.github.catvod.utils.Path;

import java.io.IOException;
import java.io.InputStream;

/**
 * Bundled runtime assets and identity for the built-in QuickJS engine.
 *
 * Upstream FongMi ships QuickJS as an external runtime plugin APK and reads
 * its scripts through RuntimeModule.QUICKJS. 小李视频 bundles the same engine
 * inside the app, so js/lib and js/vendor are read from the normal APK assets.
 */
public final class BundledRuntime {

    public static final String COMPATIBILITY_ID = "fongmi-quickjs-ng-0.17-bundled";

    private BundledRuntime() {
    }

    public static String readAsset(String path) {
        String name = path == null ? "" : path.replace("assets://", "");
        while (name.startsWith("assets/")) name = name.substring("assets/".length());
        if (name.isEmpty() || name.contains("..") || name.contains("\\")) {
            throw new IllegalArgumentException("Invalid QuickJS asset path");
        }
        try (InputStream input = Runtime.context().getAssets().open(name)) {
            return Path.readOrThrow(input);
        } catch (IOException error) {
            throw new IllegalStateException("QuickJS asset is missing: " + name, error);
        }
    }
}
