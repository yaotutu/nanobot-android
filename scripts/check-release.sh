#!/bin/sh
set -eu

# 本地推送和发布工作流共用单测与 lint 入口，避免后续改动只覆盖其中一边。
case "${1-}" in
    Dev|Release) variant=$1 ;;
    *) echo "用法: sh scripts/check-release.sh Dev|Release" >&2; exit 2 ;;
esac

# 与 CI 一致，串行运行 JVM 测试，避免 MockWebServer 在高负载下调度超时。
sh gradlew test --no-parallel --console=plain
sh gradlew ":app:lint$variant" --console=plain
