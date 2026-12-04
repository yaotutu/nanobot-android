---
name: nanobotkt-dev-release
description: 跟进 NanobotKT 推送 main 后的自动构建、签名、发布和手机客户端更新验证。
---

阅读 [发布手册](../../../docs/RELEASE.md)。按仓库规范验证、提交并推送 main，使用 gh run watch 跟进对应提交的 Android automatic update。临时故障重跑对应 run，代码修复走常规推送。确认 dev-latest 版本、源码提交及 APK 下载入口。
