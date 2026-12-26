#!/usr/bin/env bash
# One-time import of the FongMi QuickJS module from the TV repository into :quickjs.
# Run by .github/workflows/sync-quickjs.yml, or locally: bash tools/import-quickjs-from-tv.sh
set -euo pipefail

TV_REPO="${TV_REPO:-https://github.com/lei56602-glitch/TV.git}"
TV_BRANCH="${TV_BRANCH:-fongmi}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

git clone -q --depth 1 --branch "$TV_BRANCH" "$TV_REPO" "$TMP/tv"
echo "Imported from TV commit: $(git -C "$TMP/tv" rev-parse HEAD)"
SRC="$TMP/tv/quickjs/src/main"
DEST="$ROOT/quickjs/src/main"

rm -rf "$DEST/java" "$DEST/assets"
mkdir -p "$DEST"
cp -R "$SRC/java" "$DEST/java"
cp -R "$SRC/assets" "$DEST/assets"

# 1) Bundled runtime: native library ships inside the APK instead of an external plugin APK.
cat > "$DEST/java/com/fongmi/quickjs/BundledRuntime.java" <<'JAVA'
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
JAVA

cat > "$DEST/java/com/fongmi/quickjs/QuickJSLoader.java" <<'JAVA'
package com.fongmi.quickjs;

public final class QuickJSLoader {

    private static volatile boolean loaded;

    private QuickJSLoader() {
    }

    public static synchronized void init() {
        if (loaded) return;
        System.loadLibrary("quickjs-wrapper");
        loaded = true;
    }
}
JAVA

# 2) Patch upstream sources that assumed the external runtime plugin.
python3 - "$DEST" <<'PY'
import pathlib, sys
root = pathlib.Path(sys.argv[1])

spider = root / "java/com/fongmi/quickjs/crawler/Spider.java"
s = spider.read_text(encoding="utf-8")
s = s.replace("import com.fongmi.quickjs.Console;",
              "import com.fongmi.quickjs.BundledRuntime;\nimport com.fongmi.quickjs.Console;")
s = s.replace("import com.github.catvod.utils.RuntimeModule;\n", "")
s = s.replace('RuntimeModule.QUICKJS.readAsset("js/lib/spider.js")',
              'BundledRuntime.readAsset("js/lib/spider.js")')
s = s.replace('if (!(header instanceof QuickJS.Json(String text))) throw new IllegalArgumentException("Proxy response headers require an object");\n        JSONObject object = new JSONObject(text);',
              'if (!(header instanceof QuickJS.Json json)) throw new IllegalArgumentException("Proxy response headers require an object");\n        JSONObject object = new JSONObject(json.text());')
s = s.replace('if (value instanceof QuickJS.Json(String text)) value = new JSONTokener(text).nextValue();',
              'if (value instanceof QuickJS.Json json) value = new JSONTokener(json.text()).nextValue();')
assert "RuntimeModule" not in s, "Spider.java still references RuntimeModule"
assert "BundledRuntime.readAsset" in s
spider.write_text(s, encoding="utf-8")

module = root / "java/com/fongmi/quickjs/utils/Module.java"
m = module.read_text(encoding="utf-8")
m = m.replace("import com.fongmi.quickjs.ModuleBytecodeCache;",
              "import com.fongmi.quickjs.BundledRuntime;\nimport com.fongmi.quickjs.ModuleBytecodeCache;")
m = m.replace("import com.github.catvod.utils.RuntimeModule;\n", "")
m = m.replace("RuntimeModule.QUICKJS.getCompatibilityId()", "BundledRuntime.COMPATIBILITY_ID")
m = m.replace("RuntimeModule.QUICKJS.readAsset(name)", "BundledRuntime.readAsset(name)")
assert "RuntimeModule" not in m, "Module.java still references RuntimeModule"
module.write_text(m, encoding="utf-8")
print("Patched Spider.java and Module.java")
PY

# 3) Drop the old synchronous-only bridge that the new engine replaces.
for f in \
  spider-runtime/src/main/java/com/oflinetok/runtime/QuickJsHttpBridge.java \
  spider-runtime/src/main/java/com/oflinetok/runtime/QuickJsModuleBundle.java \
  spider-runtime/src/main/java/com/quickjs/XiaoLiModuleContext.java \
  spider-runtime/src/test/java/com/oflinetok/runtime/QuickJsHttpBridgeTest.java \
  spider-runtime/src/test/java/com/oflinetok/runtime/QuickJsModuleBundleTest.java; do
  [ -f "$ROOT/$f" ] && rm -f "$ROOT/$f" || true
done
rmdir "$ROOT/spider-runtime/src/main/java/com/quickjs" 2>/dev/null || true
echo "QuickJS module imported."
