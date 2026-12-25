# Embedded catalogue engine (preview29)

This module is now an Android library inside the single `com.oflinetok.app` APK.
Its non-exported ContentProvider runs in the private `:catalog` process. The
process shares the app UID: process isolation improves responsiveness, but is
not a security boundary. Therefore this module has **no external executable
loader**. The prior standalone runtime APK is not required.

Supported: declared HTTPS TVBox Type 4 JSON endpoints (home, categories,
pagination, search, detail and direct playback), automatically registered at
import. The Type 4 wire behavior follows the documented data protocol and
the request conventions in FongMi/TV's SiteApi.java. This is an independent
implementation; no upstream program code was copied. Existing CMS, playlists,
direct streams and media library sources remain in the main application's
existing adapters. API responses are bounded, HTTPS redirects are disabled,
and relative posters are resolved against the declared endpoint.
Playback now returns the full TVBoxOSC-style `playerContent` JSON (`parse`,
`jx`, `url` including quality lists and `video://`, `header`/`headers`,
`playUrl`). The app-side resolver applies the config's declared `parses` /
`flags`, site `playUrl` hints and the system WebView sniffer, and passes the
resulting headers to ExoPlayer/VLC. Only HTTP(S) media URLs are accepted;
external JAR/JS/Python parsers are still never executed.

Unsupported: arbitrary CSP JAR/DEX, native or JS/Python plugins requiring
external execution; the bundled Java core contract is not the full CatVod SDK.
A site's opaque executable reference never becomes a playable item or an
automatic download. Only publicly documented or explicitly declared data
endpoints are contacted. Legacy preview28 engine-only source records are
marked for re-identification without deleting their source IDs.

Tests exercise the actual HTTP request/response flow using a local mock server,
not third-party provider playback or device integration.
