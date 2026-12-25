# 小李视频独立运行引擎 1.0

Install the two APKs from the same build (same signing identity). The runtime
uses its own Android UID and app-private data, no access to the phone media
library or the main app's data. INTERNET is its sole platform permission.
Communication is a signature-protected, caller-checked ContentProvider.

## Register a source
From the main app's source management, choose **配置此站源的独立引擎**, then
register an authorized direct HTTPS media URL, or a source-reviewed local
DEX / JAR containing classes.dex. For executable plugins supply an
independently verified SHA-256 and the complete class name. Config files cannot
download or register executables. The loader uses the basic, source-defined
`com.github.catvod.crawler.Spider` lifecycle contract in this module. After
registration, select **连接独立运行引擎** in the main app, which reads the actual
catalogue. Catalog pages, search, episode details and direct HTTPS playback use
separate runtime calls.

This is **not** a complete CatVod SDK distribution, nor a QuickJS, Python,
Lua, Wasm, native library or VIP parsing engine. It cannot run arbitrary
third-party plugins, including plugins using missing CatVod SDK helpers.
The independent SHA-256 verifies the selected file against a trusted digest;
it does not establish trust by itself. Only register reviewed and authorized
code. A plugin runs with the companion's permissions and can access the
companion's own data and network; the companion is not a sandbox for malicious
code. No remote executable is fetched or executed automatically. Only direct
HTTPS playback without extra headers is currently supported by this protocol.

The regression fixture uses example.invalid and tests the catalogue lifecycle,
not real network or device playback. The core API signatures are interoperable
with a subset of the CatVod Java contract, independently implemented here.
