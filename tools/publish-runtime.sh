#!/usr/bin/env bash
# 触发 .github/workflows/publish-runtime.yml：下载 FongMi Python 与 Node.js 运行时模块，
# 用本项目发布密钥（signing/release.keystore.b64）重新签名后发布到 runtime-module release。
set -euo pipefail
echo "push a change to tools/publish-runtime.sh triggers the Publish Runtime Module workflow"
# 3.1.0 runtime-module trigger
