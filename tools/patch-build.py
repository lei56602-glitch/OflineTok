import pathlib
p=pathlib.Path(".github/workflows/build.yml")
s=p.read_text(encoding="utf-8")
a="          SIGNING_PASSWORD: ${{ secrets.SIGNING_PASSWORD }}\n"
b="          SIGNING_PASSWORD: ${{ secrets.SIGNING_PASSWORD || 'oflinetok-release-2026' }}\n"
if b not in s:
    assert s.count(a)==1
    s=s.replace(a,b)
a2='''          if [ -n "$SIGNING_KEYSTORE_BASE64" ]; then
            echo "$SIGNING_KEYSTORE_BASE64" | base64 -d > "$RUNNER_TEMP/release.jks"
'''
b2='''          if [ -z "$SIGNING_KEYSTORE_BASE64" ] && [ -f signing/release.keystore.b64 ]; then
            SIGNING_KEYSTORE_BASE64="$(cat signing/release.keystore.b64)"
          fi
          if [ -n "$SIGNING_KEYSTORE_BASE64" ]; then
            echo "$SIGNING_KEYSTORE_BASE64" | base64 -d > "$RUNNER_TEMP/release.jks"
'''
if 'signing/release.keystore.b64' not in s:
    assert s.count(a2)==1
    s=s.replace(a2,b2)
p.write_text(s,encoding="utf-8")
print("build.yml signing fallback patched")
