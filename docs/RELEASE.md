# Nanobot Android 自动构建与更新

| 推送分支 | 签名构建 | 下载入口 |
| --- | --- | --- |
| `main` | `:app:assembleRelease` | [最新正式版](https://github.com/yaotutu/nanobot-android/releases/latest) |
| `dev` | `:app:assembleDev` | [测试版预发布](https://github.com/yaotutu/nanobot-android/releases) |

[Android automatic update](../.github/workflows/android-publish.yml) 在两个分支使用同一个工作流计数器，生成 `0.1.x` 和对应的 Android `versionCode`。推送 `main` 会创建带 `Latest` 标记的正式版 `v0.1.x`，推送 `dev` 会创建独立的预发布条目 `v0.1.x-dev`（标记为 `Pre-release`，不影响正式版 `Latest`）。重跑沿用原版本，失败或被后来构建超越时可能跳号。发布说明包含源码提交和 `versionCode`，本地构建基线仍由 `version.properties` 提供。

两个渠道共用应用包名 `com.nanobot.android` 和现有签名配置。继续保留 `KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD` 四个 Actions Secrets。Debug APK 仅用于本地验证。

## 应用内更新

正式包默认只检查正式版。测试包默认开启「接收测试版」，同时检查两个渠道，选择 `versionCode` 最大的安装包。开关跨覆盖安装保留。关闭后只检查正式版，等待正式版的版本号超过当前安装包；已安装应用不会降级。下载后需在 Android 系统安装器确认。

## 查看结果和重试

```bash
gh run list --workflow android-publish.yml
gh run rerun <RUN_ID> --failed
gh release list --limit 5
gh release view v0.1.54-dev
```

临时故障重跑原构建。代码或工作流有问题时，修复后推送对应分支。旧构建不能把同一渠道的下载入口回退到旧版本。
