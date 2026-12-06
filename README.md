<div align="center">

# Nanobot Android

**在 Android 手机和平板上使用 Nanobot。**

由社区维护、使用 Kotlin 与 Jetpack Compose 构建的 [Nanobot](https://github.com/nanobot-ai/nanobot) 非官方 Android 客户端，连接已有 Gateway，继续对话、查看 Agent 活动、管理会话。

[![Android 7.0+](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)](#运行要求)
[![Android Build](https://github.com/yaotutu/nanobot-android/actions/workflows/android-publish.yml/badge.svg?branch=main)](https://github.com/yaotutu/nanobot-android/actions/workflows/android-publish.yml?query=branch%3Amain)

[下载正式版](https://github.com/yaotutu/nanobot-android/releases/latest) · [下载测试版](https://github.com/yaotutu/nanobot-android/releases/tag/dev-latest) · [反馈问题](https://github.com/yaotutu/nanobot-android/issues)

</div>

> [!NOTE]
> **社区非官方客户端声明**：本项目是由社区独立开发与维护的第三方 Android 客户端，**并非 Nanobot 官方项目**，与 Nanobot 官方团队无隶属关系。客户端相关问题请在本仓库 [Issues](https://github.com/yaotutu/nanobot-android/issues) 反馈，请勿向上游官方仓库提交本客户端问题。

## 界面预览

### 平板宽屏

在同一屏里浏览会话和阅读消息。设置页同样把分类与详情并排显示，两个区域可以独立滚动。

| 会话列表与聊天 | 设置分类与外观详情 |
| --- | --- |
| ![平板宽屏左侧是可搜索的会话列表，右侧是聊天和输入框](docs/images/readme/tablet-chat.png) | ![平板宽屏左侧是设置分类，右侧是外观设置](docs/images/readme/tablet-settings.png) |

<details>
<summary>查看平板会话详情</summary>

![平板宽屏的会话详情并排显示工作区、模型与自动任务](docs/images/readme/tablet-session.png)

</details>

### 手机宽度

聊天占满当前窗口，会话列表按需打开。附件菜单贴近输入区，设置按页面逐级进入。

| 聊天 | 会话抽屉 | 附件菜单 | 外观设置 |
| --- | --- | --- | --- |
| <img src="docs/images/readme/phone-chat.png" width="200" alt="手机宽度下的聊天页面" /> | <img src="docs/images/readme/phone-conversations.png" width="200" alt="手机宽度下的可搜索会话抽屉" /> | <img src="docs/images/readme/phone-attachments.png" width="200" alt="手机宽度下从输入框打开的图片和文件附件菜单" /> | <img src="docs/images/readme/phone-settings.png" width="200" alt="手机宽度下的主题、语言和显示设置" /> |

截图来自 TB300FU 实机。窄窗使用同一台平板验证手机宽度布局，聊天截图使用测试会话。

## 主要功能

- **实时对话**。接收流式回复，查看 Agent Activity、工具调用和文件变更。消息支持排队与停止，回复支持 Markdown、代码块、附件和媒体预览。
- **会话管理**。搜索、切换、置顶、归档和恢复会话。支持新建会话时选择工作区，Gateway 提供浏览能力时可按目录选择。
- **自适应布局**。窄窗使用单栏聊天和会话抽屉，空间足够时使用会话与聊天双栏。设置、会话详情和目录选择也会根据可用窗口调整。
- **连接与偏好**。管理 Gateway 连接、查看运行状态，调整主题、语言和显示密度。高级 Gateway 配置可通过官方 WebUI 完成。
- **应用内更新**。从 GitHub Release 检查并下载新版，最后由 Android 系统安装器确认。

## 下载与安装

1. 准备一套设备可以访问的 Nanobot Gateway，并取得 Gateway 地址与 Bootstrap Secret。
2. 从 [正式版](https://github.com/yaotutu/nanobot-android/releases/latest) 或 [测试版](https://github.com/yaotutu/nanobot-android/releases/tag/dev-latest) 下载 APK。设备架构不确定时，选 `app-universal-release.apk` 或 `app-universal-dev.apk`。
3. 在 Android 确认安装，打开应用并输入 Gateway 地址和 Bootstrap Secret。

### 选择更新渠道

| 渠道 | 来源 | 默认更新范围 |
| --- | --- | --- |
| 正式版 | `main` | 只检查正式版 |
| 测试版 | `dev` | 比较正式版和测试版，选版本最高的包 |

在 **设置 → 检查 App 更新 → 接收测试版** 可调整更新范围。开关关闭后，若已装的测试版比当前正式版更新，客户端会等待更高版本的正式版。两个渠道共用签名、应用 ID 和递增的 `versionCode`，可以向上覆盖安装。发布详情见 [发布手册](docs/RELEASE.md)。

## 运行要求

- Android 7.0（API 24）或更高版本。
- 设备能访问正在运行的 Nanobot Gateway。
- 安装或应用内更新 APK 时，需要 Android 对下载来源授予安装权限。

## 本地开发

使用仓库的 Gradle Wrapper，准备 JDK 17 和 Android SDK Platform 37。日常开发使用 `dev`，`main` 用于正式发布。

```bash
# 构建 Debug APK
sh gradlew :app:assembleDebug --console=plain

# 全模块 JVM 测试
sh gradlew test --no-parallel --console=plain
```

Debug APK 位于 `app/build/outputs/apk/debug/`。设备、Gateway 地址与验证约定见 [工程协作规范](AGENTS.md)。

## 技术架构

**主要技术栈**

- Kotlin、Coroutines、StateFlow
- Jetpack Compose、Material 3 Expressive、Navigation Compose
- Hilt、KSP
- OkHttp HTTP/WebSocket
- Kotlinx Serialization
- AndroidX Lifecycle、SavedStateHandle
- 本地持久化与启动缓存

<details>
<summary><strong>查看模块结构与依赖方向</strong></summary>

```text
app/                     应用组合根、导航、Root 状态和 Hilt 组装
core/model/              共享数据模型与序列化模型
core/network/            Gateway HTTP/API 客户端
core/transport/          Gateway WebSocket/实时传输
core/persistence/        本地持久化
core/designsystem/       共享 Compose 设计系统
core/workspace-contract/ 跨 Feature 的 Workspace 最小能力契约
feature/auth/            登录与认证
feature/chat/            会话、消息时间线、发送与媒体预览
feature/sidebar/         会话列表及其管理入口
feature/workspaces/      Workspace 管理
feature/settings/        设置、运行状态与应用更新
feature/apps/            Apps 管理
feature/skills/          Skills 管理
feature/automations/     Automations 管理
feature/channels/        Channels 管理
feature/security/        Security 管理
```

```text
app -> feature/* -> core/*
app -> core/*
feature/* -> core/*-contract
```

</details>

## 项目文档

- [工程协作规范](AGENTS.md)
- [UI 规则](docs/UI_RULES.md)
- [专项验证记录](docs/SMOKE_TEST.md)
- [发布流程](docs/RELEASE.md)
- [变更记录](docs/CHANGELOG.md)

## 反馈与参与

欢迎在 [Issues](https://github.com/yaotutu/nanobot-android/issues) 提交反馈。请附上应用版本、Android 版本、设备型号和复现步骤。截图或日志请先去除凭据、真实会话和个人数据。
