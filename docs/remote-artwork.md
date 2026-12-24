# Remote artwork

Public builds use regular image loading; AES decryption is disabled unless the operator
provides a key, IV and exact HTTPS host allowlist. Configure the following in the
already ignored root local.properties file (do not commit credentials):

    cover.aes.key=
    cover.aes.iv=
    cover.aes.salt=
    cover.aes.hosts=

Key and IV accept 16 UTF-8 bytes, hex: followed by 32 hexadecimal digits, or base64:
followed by a standard Base64-encoded 16-byte value. Hosts are comma-separated exact
hostnames. No key lookup, key derivation, or third-party access-control bypass is
performed. The optional salt is reserved for cache namespace/versioning; raw AES-CBC
does not use a salt. Only configure sources you are authorized to decrypt.

BuildConfig values are not confidential in a distributed APK. Do not distribute APKs
containing private service credentials. Missing settings leave standard artwork working.
Production images are not included in tests; the fixture is a synthetic 2×2 WebP.

The fetcher is scoped to the shared SourceCover request parameter; remove its factory
registration to restore Coil's ordinary HTTP handling. Transformed disk entries use a
separate key namespace to avoid conflicting with Coil's default HTTP metadata. The cache
is bounded to 150 MiB. Preview prefetch is limited to the next 18 entries, two speculative
requests at a time, with a shared six-download limit.
