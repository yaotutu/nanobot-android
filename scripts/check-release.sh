#!/bin/sh
set -eu

# 本地推送和发布工作流共用单测与 lint 入口，避免后续改动只覆盖其中一边。
case "${1-}" in
    Dev|Release) variant=$1 ;;
    *) echo "用法: sh scripts/check-release.sh Dev|Release" >&2; exit 2 ;;
esac

# 串行执行可降低 MockWebServer 的宿主机调度压力。显式重跑整个测试任务图，
# 防止推送检查仅凭 UP-TO-DATE 或构建缓存放行、漏掉本轮实际执行才会暴露的超时。
sh gradlew test --rerun-tasks --no-parallel --console=plain
sh gradlew ":app:lint$variant" --console=plain
