# NanobotKT 自动构建与更新

推送 `main` 后，[Android automatic update](../.github/workflows/android-publish.yml) 自动运行 JVM 测试和 Android Lint，构建稳定签名的 `com.nanobotkt` APK，并更新唯一的 [手机下载入口](https://github.com/yaotutu/nanobotkt/releases/tag/dev-latest)。

- 每次推送由该 workflow 分配一个版本。首个自动版本为 `0.1.34-dev`，Android `versionCode` 为 `35`。后续推送各加一，重跑沿用原版本。失败或被更新构建超越时，已发布版本可能跳号。
- `version.properties` 提供本地构建基线。CI 通过 Gradle 参数传入版本，无需生成版本提交、回写仓库或手动执行发布脚本。
- 下载入口沿用 `dev-latest` 和 `app-universal-dev.apk`，保持既有安装可升级。当前包的源码提交记录在 Release 说明里。
- 手机打开聊天后自动查询，提示有新版。也可以在设置页直接检查。下载后仍在 Android 系统安装器确认。
- 发布签名继续使用现有 `KEYSTORE_BASE64`、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD` 四个 Actions Secrets。保留现有 keystore，Debug APK 仅在本地验证。

## 查看结果和重试

```bash
gh run list --workflow android-publish.yml --branch main
gh run rerun <RUN_ID> --failed
gh release view dev-latest
```

临时故障重跑原构建。代码或工作流有问题时，修复后正常推送 `main`。旧构建不能覆盖已发布的新版本。
