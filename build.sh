#!/usr/bin/env bash
# 用法: ./build.sh testDebugUnitTest assembleRelease
cd "$(dirname "$0")" || exit 1
base=${ANDROID_DEV:-/root/android-dev}
export ANDROID_HOME=${ANDROID_HOME:-$base/sdk}
opts=()
# ARM 主机上用 qemu 运行 Google 官方 x86 aapt2
[[ $(uname -m) == aarch64 ]] && opts+=("-Pandroid.aapt2FromMavenOverride=$base/bin/aapt2")
exec "$base/gradle-9.7.1/bin/gradle" --console=plain --no-watch-fs "${opts[@]}" "$@"
