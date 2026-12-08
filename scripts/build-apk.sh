#!/usr/bin/env bash
# 编译发布版 APK，复制到 dist/（或环境变量 SK_OUT 指定的目录）并打印签名信息。
# 用法：bash scripts/build-apk.sh
# 构建环境不在 PATH 上时，可以用 SK_ENV 指向一个设置 JAVA_HOME / ANDROID_HOME 的脚本。
set -euo pipefail
if [ -n "${SK_ENV:-}" ]; then source "$SK_ENV"; fi
cd "$(dirname "$0")/.."
./gradlew --no-daemon -q :app:assembleRelease
version=$(grep -m1 'versionName =' app/build.gradle.kts | sed -E 's/.*"([0-9][^"]*)".*/\1/')
out="${SK_OUT:-dist}"
mkdir -p "$out"
cp app/build/outputs/apk/release/app-release.apk "$out/spark-keeper-$version.apk"
signer=$(ls -d "${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"/build-tools/*/ 2>/dev/null | sort -V | tail -1)
if [ -n "$signer" ]; then
  tool="$signer/apksigner"; [ -f "$tool.bat" ] && tool="$tool.bat"
  "$tool" verify --print-certs "$out/spark-keeper-$version.apk" | grep -E "^Verifies|Signer: certificate (DN|SHA-256)" || true
fi
ls -l "$out/spark-keeper-$version.apk"
