<div align="center">

# Nanobot Android

**在 Android 手机和平板上使用 Nanobot。**

由社区维护、使用 Kotlin 与 Jetpack Compose 构建的 [Nanobot](https://github.com/nanobot-ai/nanobot) 非官方 Android 客户端，连接已有 Gateway，收发实时消息、查看带动画的执行记录，并在手机和平板上管理会话。

[![Android 7.0+](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android&logoColor=white)](#运行要求)
[![Android Build](https://github.com/yaotutu/nanobot-android/actions/workflows/android-publish.yml/badge.svg?branch=main)](https://github.com/yaotutu/nanobot-android/actions/workflows/android-publish.yml?query=branch%3Amain)

[下载正式版](https://github.com/yaotutu/nanobot-android/releases/latest) · [下载测试版](https://github.com/yaotutu/nanobot-android/releases) · [反馈问题](https://github.com/yaotutu/nanobot-android/issues)

</div>

> [!NOTE]
> **社区非官方客户端声明**：本项目是由社区独立开发与维护的第三方 Android 客户端，**并非 Nanobot 官方项目**，与 Nanobot 官方团队无隶属关系。客户端相关问题请在本仓库 [Issues](https://github.com/yaotutu/nanobot-android/issues) 反馈，请勿向上游官方仓库提交本客户端问题。

## Agent 执行记录

回复生成时，聊天内会显示当前步骤、正在调用的工具和已用时间。点按活动摘要即可打开**执行记录**，顺着动态轨迹查看工具调用、并行子任务和文件变更。分支随事件逐步展开，回到历史对话也可以打开这一轮的记录。

| 执行记录 | 分支展开 |
| --- | --- |
| <img src="docs/images/readme/execution-record.png" width="440" alt="Android 执行记录弹窗，彩色轨迹展示并行子任务的分流与汇合" /> | <img src="docs/images/readme/execution-trajectory.gif" height="340" alt="执行轨迹动画，多条并行分支从主线逐步展开" /> |

截图和动图均取自 TB300FU 平板。截图保留完整的执行记录弹窗，任务内容已遮盖；动图聚焦分支展开。

## 界面预览

平板宽屏可以并排浏览会话与聊天，设置也支持分类和详情双栏。窄窗使用单栏聊天与按需打开的会话抽屉。

| 会话列表 | 设置与外观 |
| --- | --- |
| <img src="docs/images/readme/conversation-list.png" width="225" alt="会话列表显示单行名称与右对齐的相对时间，置顶图钉紧跟名称" /> | <img src="docs/images/readme/tablet-settings.png" width="560" alt="平板设置双栏，左栏显示 Gateway 和设置分类，右栏显示采用中性色的外观控件" /> |

<details>
<summary>查看手机宽度下的聊天与附件</summary>

| 聊天 | 附件菜单 |
| --- | --- |
| <img src="docs/images/readme/phone-chat.png" width="200" alt="手机宽度下的聊天页面" /> | <img src="docs/images/readme/phone-attachments.png" width="200" alt="从输入框打开图片和文件附件菜单" /> |

</details>

截图来自 TB300FU 实机，窄窗使用同一台平板验证。会话列表已遮盖真实名称。

## 主要功能

- **实时聊天**。支持流式回复、消息排队与停止。Markdown 代码块支持语法高亮，复制代码或整条回复时会显示确认反馈。图片、文件及媒体可在会话内预览。
- **会话管理**。左侧列表显示单行名称和最近活动时间，置顶图钉跟在名称后面。短按切换会话，长按可置顶、重命名、归档或删除。搜索仍可匹配消息摘要和工作区。
- **未读提醒**。聊天右缘汇总其他会话的未读和运行状态。点开后可以扫一眼最新回复，再跳转到对应会话。
- **工作区**。新建会话可选择工作区。会话详情展示当前工作区访问范围，以及 Gateway 报告的限制执行方式。
- **连接与外观**。管理 Gateway 连接和查看版本，调整主题、语言和显示密度。浅色与深色共用中性控件配色，暖橙用于发送箭头和未读点等小面积提示。高级 Gateway 配置可通过官方 WebUI 完成。
- **应用内更新**。从 GitHub Release 检查和下载新版，再由 Android 系统安装器确认。

## 下载与安装

1. 从 [正式版](https://github.com/yaotutu/nanobot-android/releases/latest) 或 [测试版](https://github.com/yaotutu/nanobot-android/releases)（标记为 `Pre-release`）下载 APK。设备架构不确定时，选 `app-universal-release.apk` 或 `app-universal-dev.apk`。
2. 在 Android 上确认安装，打开应用，按下文连接自己的 Nanobot。

### 连接自己的 Nanobot

**服务端版本要求**。本项目的 Android 测试版要求 Nanobot Gateway 更新到 **v0.5.0**。已有部署请先升级服务端并重启 Gateway，再连接 Android 客户端。可在服务端运行 `nanobot --version` 确认安装的版本。会话归档、取消归档及管理操作使用该版本的 WebUI 协议。 [Nanobot v0.5.0 发布页](https://github.com/HKUDS/nanobot/releases/tag/v0.5.0)

在运行 Nanobot 的电脑或服务器上启动 `nanobot webui`。如果使用已有部署，向管理员索取下表中的两项。首次部署时，在 WebUI 的 **Settings → Models** 配置模型，以便连接后发送消息。

| App 输入项 | 填什么 | 从哪里找 |
| --- | --- | --- |
| **Gateway 地址** | 手机能访问的 WebUI 基础地址，带 `http://` 或 `https://`。直接连接时填写服务器的可达 IP 或域名及 WebUI 端口，默认端口为 `8765`。 | 使用部署时提供的访问地址。若启动终端显示的地址只能在服务器本机打开，先让 WebUI 监听手机可达的网卡，并检查防火墙是否允许访问该端口。局域网部署时，可先用手机浏览器打开基础地址确认网络可达。 |
| **引导密钥（Bootstrap Secret）** | 填写服务端配置中的原始密钥值。 | 在该 Nanobot 实例的 `config.json` 中找 `channels.websocket.tokenIssueSecret`，该字段为空时使用 `channels.websocket.token`。如果启动终端给出的登录链接带有 `#/?bootstrapSecret=…`，其中的参数就是引导密钥。若链接中的值经过 URL 编码，直接从配置复制原值。 |

项目验收环境的地址为 `http://192.168.55.195:8765/`。连接自己的部署时，填写你自己的 WebUI 基础地址。将登录链接中 `#` 前的地址和引导密钥分别填入对应字段。模型 Provider API Key 在服务端配置。App 验证成功后会向 Gateway 获取 HTTP 和 WebSocket 令牌。

在 **连接 nanobot** 页面填好两项，点击 **验证并连接**。进入聊天后，新建或打开一个会话，发送一条消息并确认收到回复。需要更换部署或更新密钥时，打开 **设置**，点击手机上的 **服务器连接** 或平板双栏中的 **Gateway**，然后在服务器连接区域选择 **更换 Gateway 配置**。

如果连接超时，先检查手机能否访问 WebUI 地址。若 Gateway 拒绝认证，核对引导密钥与该地址对应的 Nanobot 实例是否一致。登录链接中含有密钥，请勿将完整链接或密钥发到截图、日志或 Issue 中。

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

## 根目录导航

| 路径 | 用途 |
| --- | --- |
| `app/`、`feature/`、`core/` | 应用组装、业务模块和共享底层代码 |
| `docs/`、`scripts/` | 项目文档、验收说明和维护脚本 |
| `gradle/`、`gradlew`、`gradlew.bat` | Gradle Wrapper 和依赖版本目录 |
| `settings.gradle.kts`、`build.gradle.kts`、`gradle.properties`、`version.properties` | 模块声明、根构建配置和版本基线 |
| `.github/`、`.agents/`、`.codex/` | CI 发布和项目协作配置 |

Gradle 缓存、构建输出、机器专属配置和本地签名文件均由 Git 忽略。

## 技术架构

**主要技术栈**

- Kotlin、Coroutines、StateFlow
- Jetpack Compose、Material 3 Expressive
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
feature/chat/            聊天状态与对外入口
  composer/              输入、草稿、语音交互与发送队列
  data/                  发送载荷和输入目录读取
  media/                 附件、录音和文件预览
  timeline/              历史读取、重连补读、流式折叠与投影
  ui/                    聊天界面、消息展示和会话详情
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
