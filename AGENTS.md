# NanobotKT Agent 规范

本文件是 **NanobotKT Android 客户端工程** 的工作约定，适用于在本仓库中工作的所有 Agent。

- macOS 工作区：`/Users/yaotutu/Desktop/code/nanobotkt`
- Windows 同步工作区：`C:\Users\Administrator\AndroidStudioProjects\nanobotkt`
- Nanobot 服务端源码：`/Users/yaotutu/Desktop/code/nanobot`

> 本文件只约束 NanobotKT 客户端，不自动约束同级的 Nanobot 服务端。

---

## 1. 最高优先级规则

以下规则由用户手工维护。除非用户明确要求，不要修改本节内容。

1. 所有新增或修改的代码都必须添加详细的中文注释。注释应重点说明状态转换、竞态保护、接口边界、错误处理和不直观的业务规则；不要只为显而易见的语句添加无意义注释。
2. `/Users/yaotutu/Desktop/code/nanobot` 是服务端源码固定路径。除非用户明确要求，禁止修改、格式化、重置、清理或删除该目录中的内容。
3. NanobotKT 是 Android 手机客户端，唯一允许连接的服务端入口是 `http://192.168.55.195:8765/`。HTTP、Bootstrap 与 WebSocket 都必须使用该主机和 `8765` 端口；WebSocket 只能在此入口上使用服务端下发的路径与令牌。除非用户明确指定新的服务端地址，禁止使用或替换为 `127.0.0.1`、`localhost`、`10.0.2.2`、`18790` 或任何其他主机/端口，禁止通过 `adb reverse` 端口映射绕过此约束，也禁止把服务端内部监听地址当成客户端连接地址。
4. 禁止过度设计。这里的“禁止过度设计”是指禁止没有真实问题支撑的预测式抽象、套层和框架化，不等于禁止重构。
5. 项目仍处于早期开发阶段，产品完成度较低，架构尚未冻结。发现明确的职责混乱、并发风险、生命周期漏洞、错误依赖方向或明显维护成本时，应积极重构，不要因为功能已经可用而保留已确认的结构问题。
6. 必要重构可以调整文件结构、模块内部职责、公开接口和跨模块组装方式；但必须有具体问题、清晰收益和匹配的验证，避免只为了形式统一、行数、设计模式或未来假设进行改造。

---

## 2. 开始任务前：先确认背景与实时状态

每次开始任务都必须先执行：

```bash
git status --short
git branch --show-current
git log -1 --oneline --decorate
git rev-parse HEAD
git rev-parse origin/main
git branch -vv
```

- 识别已有修改和未跟踪文件，保留归属不明的变更。开始编辑前先确认本轮目标、当前分支及其上游。`dev` 用于开发和 Dev 预发布，`main` 用于正式 Release。
- 在授权范围内持续推进实现、验证和平板验收，按 §7 收尾。检查失败时先排查并重跑受影响的验证。只有范围、授权或外部依赖需要用户决定时才暂停对应步骤。
- 用户限定当前阶段时，以该阶段的验收为完成门槛。最终报告区分已验证结果、外部阻塞和仍待处理的既有改动。

---

## 3. 产品参考与实现边界

### 3.1 移动端产品与实现边界

NanobotKT 优先打通手机上的日常工作流，包括连接 Gateway、发送与继续对话、查看实时回复和 Agent Activity，以及查找和管理会话。Settings 首页聚焦 Gateway 连接与管理、外观、应用更新和账户操作。高级配置优先使用官方 WebUI。仓库中已有的管理模块按实际 Android 入口和使用需求维护。

- 先查 Android 当前入口、实现和测试，确认手机上的操作与反馈。新增入口时同时说明移动端使用场景和 Gateway 已支持的操作。
- 协议和业务语义有疑问时，只读查阅同级 Nanobot 服务端。WebUI 入口在 `webui/src/App.tsx`、`webui/src/lib/api.ts` 和 `webui/src/components/settings/`。历史事件与输出协议可从 `nanobot/webui/transcript.py` 和 `nanobot/webui/outbound_wire.py` 开始追踪。以对应版本的上游源码和实际行为为依据。
- 修改 Android UI 或交互前读 [UI 规则](docs/UI_RULES.md) 和 [Material 3 技能](.codex/skills/material-3/SKILL.md)。遇到导航等专项问题时查 [Android 移动设计技能](.codex/skills/mobile-android-design/SKILL.md)。页面布局、触控、输入和返回采用 Android 原生 Compose，视觉与交互按 [Material 3 Expressive](https://m3.material.io/) 验收。

### 3.2 真实能力优先

- 新增 UI 前，先确认 Gateway API、HTTP 响应、WebSocket 事件和数据模型确实支持该能力。
- 不伪造后端响应、配对码、Provider 配置、成功状态或不存在的操作。
- 不添加官方参考中不存在的 Android Restart 按钮。
- 不添加官方参考中不存在的 assistant Retry/Regenerate 操作按钮。
- 底层已有能力不等于产品应暴露对应 UI；产品边界必须以官方实现和真实后端能力为准。

### 3.3 关键回归路径

以下行为属于敏感关键路径。修改前必须先阅读现有实现和测试，修改后同步更新测试并重新验证：

- **会话与导航**。新会话首次发送、`reconcileSessionSelection`、`drafting-new-topic` guard、首次空 Sidebar 下的选择恢复，以及切换、置顶、归档、恢复和删除。
- **聊天与本地队列**。草稿入队与清理的原子性、会话隔离、队首认领、停止后暂停自动发送、重连后重新核对。发送结果不确定时保留队首并从 Gateway 规范历史核对，禁止自动重发或越过队首。
- **历史与实时状态**。WebSocket 连接、重连、流式消息和结束事件。历史需覆盖旧消息快照和新版 Gateway 事件投影，核对文本、附件与已有 Agent Activity。HTTP 刷新、实时事件和进程恢复都可能改变时间线。
- **认证与恢复**。Root `SavedStateHandle` 恢复、认证范围变化和 logout 清理。避免上一登录会话的内存状态、本地草稿或在途回调污染后续会话。
- **应用更新**。版本比较、渠道映射、Release 资源选择、下载状态及安装 Intent。

修改这些路径时，应遵循：先稳定复现或写清行为契约，再用单元测试锁定状态转换，最后修改实现并重新运行相关模块测试。编译成功不能替代 UI 或状态行为验证。

---

## 4. 工程结构与依赖方向

主要模块职责：

```text
app/                    应用组合根、导航、Root 状态和 Hilt 组装
core/model/             共享数据模型与序列化模型
core/network/           Gateway HTTP/API 客户端
core/transport/         Gateway WebSocket/实时传输
core/persistence/       草稿、消息队列、启动缓存等本地持久化
core/designsystem/      共享 Compose 设计系统
core/workspace-contract/ 跨 feature 的 Workspace 最小能力契约
feature/auth/           登录与认证
feature/chat/           会话、消息时间线、发送与媒体预览
feature/sidebar/        会话列表数据及其管理操作
feature/workspaces/     Workspace 管理
feature/settings/       设置、运行状态与应用更新
feature/apps/           Apps 管理
feature/skills/         Skills 管理
feature/automations/    Automations 管理
feature/channels/       Channels 管理
feature/security/       Security 管理
```

依赖方向：

```text
app -> feature/* -> core/*
app -> core/*
feature/* -> core/*-contract
```

必须遵守：

- `core` 不得依赖 `feature` 或 `app`。
- 一个 feature 不应直接读取另一个 feature 的 UI 状态。
- 跨 feature 共享能力时，优先抽取到 `core:<capability>-contract`，只暴露稳定且最小的接口。
- `app` 是组合根，负责把多个 feature 和全局状态组装起来。
- `core:workspace-contract` 是现有契约拆分的参考示例。
- 不为简单功能过度创建空的 `domain/` 或无实际用途的抽象。

需要拆分 feature 职责时，优先采用：

```text
feature/<name>/src/main/java/com/nanobotkt/feature/<name>/
├── data/       Repository、DataSource、远程/本地数据访问实现
├── domain/     独立业务规则；没有业务规则时可以省略
├── ui/         Screen、ViewModel、UI state、UI event
└── di/         Hilt Module 和绑定
```

---

## 5. Kotlin、Compose 与状态管理

### 5.1 Material 3 Expressive 与自适应 UI

- `docs/UI_RULES.md` 是本项目 UI 组件选择、页面组合和视觉语义的详细规范；修改 Compose UI 前应先阅读与当前页面类型相关的章节。
- Material 3 已提供完整能力时，优先直接使用标准组件，例如 `Scaffold`、`TopAppBar`、`ListItem`、`Button`、`IconButton`、`OutlinedTextField`、`SearchBar`、`ModalBottomSheet`、`DropdownMenu` 和标准进度组件；不要用手写 `Row`、固定高度或私有绘制重复实现标准组件。
- 页面级标题栏统一使用 Material 3 `TopAppBar` 系列，并由 `Scaffold` 或所属容器统一处理系统栏 inset。`ModalBottomSheet` 等已经确定内容起点的容器内，可以显式清空重复 inset，但仍应保留标准 TopAppBar 的排版、语义和触控目标。
- 页面级列表搜索优先复用 `core:designsystem` 中的 `NanobotSearchBar`；下拉菜单、选择器内部的局部筛选可以继续使用 `OutlinedTextField`，不要为了形式统一强行套用页面级 SearchBar。
- Settings 和配置表单不得使用无业务必要的固定字段宽度。手机宽度下优先 `fillMaxWidth()`；为保证平板、横屏和大窗口的可读性，可以组合 `widthIn(max = ...)` 限制行长。图标尺寸、触控目标、Spacer 和明确的最小尺寸不属于此限制。
- 所有用户可见静态文案和无障碍 `contentDescription` 必须放入 Android string resources；默认资源使用英文，并同步维护项目已有的简体中文资源目录。服务端返回值、用户输入和纯调试文本不做资源化。
- 只有稳定、跨 Feature 的产品组合才进入 `core:designsystem`；Feature 专属业务组件留在所属模块。不得仅为了统一名称给每个 Material 3 基础组件增加一层包装。
- UI 调整至少检查 Light/Dark、大字体、窄屏和宽屏下的布局风险；按 §8.7 在指定平板上验证触控、焦点、滚动、系统栏和返回行为。

### 5.2 Kotlin、Compose 与状态管理

- Kotlin/Java 生产代码优先使用不可变数据、纯函数和表达式式写法。
- 若任务涉及 JavaScript/TypeScript，优先采用纯函数、不可变数据和显式数据转换，避免依赖可变共享状态。
- 优先使用 `val`、不可变集合、`data class`、`StateFlow` 和单向数据流；避免可变全局状态。
- Composable 负责渲染和事件转发，不直接承载网络请求、磁盘写入或复杂业务规则。
- 网络、磁盘和 WebSocket 等副作用必须放在 Repository、DataSource、Transport 或明确的 Use Case 中。
- ViewModel 负责 UI 状态编排和事件入口；Repository 负责数据访问、缓存和会话生命周期。
- 对外暴露只读 `StateFlow`，不要暴露 `MutableStateFlow`。
- Hilt Module 放在所属 feature 的 `di/` 中，不要把 feature 专属绑定塞进 `app`。
- UI 模型不要泄漏到 `core` 或其他 feature；跨 feature 只共享能力契约和必要的数据模型。
- 文件包名必须与目录职责一致。
- 修改代码时优先保持范围可解释、过程可验证；若已确认问题跨越多个文件或模块，可以进行必要的系统性重构，但不要夹带与目标无关的重构或全仓库格式化。
- 不以“项目功能已基本完成”“当前代码还能运行”或“避免改动过大”为理由推迟已确认的架构问题；也不以“项目处于早期”为理由进行没有明确收益的重写。

---

## 6. 修改范围、协作与 Agent 委派

- 只修改当前任务必需的文件。
- 修改前后检查 `git diff`，确认没有混入无关变化。
- 发现其他 Agent 或用户的修改时，基于当前内容调整，不要用旧版本覆盖。
- Subagent 只处理范围小、边界明确、容易验收的简单任务；不要为了并行而并行。
- 架构设计、复杂调查、模糊需求、跨模块改造、关键路径集成和最终验证由主 Agent 负责。
- 委派写入任务时必须明确文件或模块所有权，保证不同 Agent 的写入范围不重叠。
- Subagent 返回后必须审查其实际改动和验证结果，不能直接假设正确。
- 最终汇总必须说明是否使用 Subagent、其任务范围以及实际影响。

---

## 7. Git 与敏感信息安全

除非用户明确要求，否则禁止：

- `git reset`
- 用 `git checkout` 覆盖文件
- `git clean`
- 递归删除或移动未知目录
- 改写历史或 force-push
- 创建 PR、删除远程分支，或执行下述开发收尾及已明确授权流程之外的推送

每项功能开发、缺陷修复或重构完成后，必须按 **测试 → 暂存 → 提交 → 推送** 的顺序收尾。本规则授权将已验证的业务提交普通推送到当前开发分支对应的远端分支，无需逐次确认；不授权直接推送 `main`、发布、改写历史或 force-push。用户明确要求暂不提交或推送时，以当次要求为准。

1. 按 §8 执行与改动相匹配的检查和测试；需要运行客户端时只用 §8.7 指定平板。必要验证失败或受阻时先修复或报告阻塞，不进入暂存、提交和推送。
2. 检查 `git status --short` 和 `git diff`，只暂存本任务产生且已经验证的文件。
3. 暂存后检查 `git diff --cached --stat` 与 `git diff --cached --check`。
4. 确认没有凭据、日志、截图、APK、构建缓存或临时文件，再提交。
5. 提交后确认工作区状态、提交哈希和提交信息。
6. 普通推送到对应的远端开发分支，确认远端提交与本地一致。上游归属不清、待推送范围混入其他任务的提交，或远端拒绝推送时，先核实并报告，不强推。

以下内容禁止进入代码、日志、截图、测试产物或提交：

- bootstrap secret
- Token、Cookie、Session 信息
- Provider API Key
- 渠道凭据、私钥和真实用户数据

发布相关任务必须遵守：

- `docs/RELEASE.md` 是版本递增、Dev 预发布和正式 Release 的唯一操作入口；执行前先完整阅读，不根据 Actions 日志自行猜测流程。
- 只有用户明确要求发布时，才允许运行 `scripts/release.sh`；脚本要求显式传入 `dev` 或 `release`，并校验当前分支分别为 `dev` 或 `main`；通过后才会修改版本文件、更新日志并创建本地提交。
- 不手工制造发布版本提交，不在 GitHub Actions 中修改版本号，也不把 Debug APK 当作可发布升级包。
- 普通开发推送遵循本节收尾规则。发布准备提交的推送、tag、GitHub Release 和 `dev-latest` 变更仅按用户已授权的发布流程执行。
- 用户显式调用 `$nanobotkt-dev-release`，或明确要求“执行 Dev 收尾发布闭环”时，必须使用项目级 `.codex/skills/nanobotkt-dev-release/SKILL.md`。该请求视为对当前任务范围内代码整理、验证、业务提交、执行 `scripts/release.sh dev`、脚本自动 push、Actions 监控以及 CI 失败修复/提交/push/重触发的明确授权；不授权正式 Release、服务端修改、无关重构、历史改写或手工操作 `dev-latest`。
- Dev 版本准备提交创建后，CI 失败时禁止再次执行 `scripts/release.sh dev`：临时故障重跑原 run 的失败 jobs；代码或 workflow 故障修复并提交后，使用 `workflow_dispatch` 在当前 `dev` HEAD 上沿用同一版本重新构建。

---

## 8. 验证要求

验证范围必须与改动范围匹配。未运行的命令不得声称已通过。

### 8.1 通用检查

```bash
git diff --check
```

### 8.2 App、Root 与全局状态

```bash
sh gradlew :app:testDebugUnitTest :app:assembleDebug --console=plain
```

### 8.3 Chat

```bash
sh gradlew :feature:chat:compileDebugKotlin :feature:chat:testDebugUnitTest --console=plain
```

### 8.4 Workspaces

```bash
sh gradlew :feature:workspaces:compileDebugKotlin :feature:workspaces:testDebugUnitTest --console=plain
```

### 8.5 Settings

```bash
sh gradlew :feature:settings:compileDebugKotlin :feature:settings:testDebugUnitTest --console=plain
```

### 8.6 其他模块

修改其他 feature 或 core 模块时，至少运行对应模块的编译和单元测试。例如：

```bash
sh gradlew :core:network:testDebugUnitTest --console=plain
sh gradlew :feature:channels:compileDebugKotlin :feature:channels:testDebugUnitTest --console=plain
```

### 8.7 指定平板真机验收（完成门槛）

每轮修改（包括纯文档改动）都必须用当前工作区构建最新 Debug APK，安装到指定平板，并完成与改动范围相符的验收，才能标记为完成。纯文档等无运行时行为变化的改动，至少验证安装、启动和进入预期首屏；有运行时变化的改动，必须实际操作受影响的路径并核对预期结果。仅构建成功、仅安装成功或沿用旧安装包的结果均不算通过。设备不可用、安装失败或验收未通过时，明确报告未完成，不进入暂存、提交或推送。

所有客户端运行测试（包括 UI、导航、登录、会话、进程恢复、WebSocket 和端到端 Smoke Test）必须通过 USB 平板 `TB300FU`（ADB 序列号 `HGR496PP`）上安装的 NanobotKT 客户端执行。ADB 命令必须显式指定 `-s HGR496PP`；不得用模拟器、其他设备或直接调用 Gateway API 替代。平板不可用时，报告真机验证被阻塞，不得以其他环境的结果判定通过。构建、静态检查和 JVM 单元测试仍按前述命令执行，但不能代替平板验证。

端到端消息测试必须在平板客户端内发送，并在同一会话的时间线中确认测试消息和对应回复均可见。服务端 API、日志和源码只能用于定位问题，不能作为平板界面通过的证据。执行真机验证时：

1. 确认设备型号和连接状态，记录入口、前置条件、步骤和预期结果。
2. 在仓库根目录执行下列构建和安装命令。确认 APK 包名为 `com.nanobotkt.debug`，构建配置与客户端显示的 Gateway 地址符合 §1。

   ```bash
   adb -s HGR496PP get-state
   adb -s HGR496PP shell getprop ro.product.model
   sh gradlew -PNANOBOT_SERVER_URL=http://192.168.55.195:8765 :app:assembleDebug --console=plain
   adb -s HGR496PP install -r app/build/outputs/apk/debug/app-universal-debug.apk
   adb -s HGR496PP shell am start -W -n com.nanobotkt.debug/com.nanobotkt.MainActivity
   ```

3. 操作受影响的路径，核对 UI 和 logcat 中的结果，检查 `FATAL EXCEPTION`、ANR、Force Finish 和异常进程死亡。验收证据保存在仓库外，留存前先检查并去除凭据、真实会话内容和用户数据。
4. 验证真实进程恢复时，先返回 HOME，再使用 `adb -s HGR496PP shell am kill com.nanobotkt.debug`。确认旧 PID 消失、新 PID 产生并看到 `LaunchState: COLD`。
5. 汇总实际验收路径与截图、日志和脱敏 UI dump 的绝对路径。

---

## 9. Smoke Test 工作方式

按 §8.7 在指定平板上执行。每次覆盖一个明确场景，优先验证只读导航和本地操作。遇到异常先稳定复现，再结合上游源码与日志定位。修复后重跑受影响的工程检查和同一设备路径。

涉及真实 Gateway 写入、Provider、渠道或 Automation 时，执行前后记录影响，只操作当前任务授权的范围。专项结果可按需记入 [历史验证记录](docs/SMOKE_TEST.md)。其中旧设备、地址和命令仅用于追溯，当前操作以 §1 和 §8.7 为准。

---

## 10. 最终汇总要求

完成任务后，最终回复必须说明：

- 本轮完成了什么，以及明确没有做什么。
- 修改了哪些文件或模块。
- 运行了哪些构建、单元测试、静态检查和指定平板真机验证。
- 哪些内容未验证、被外部条件阻塞或仍有风险。
- 是否产生真实 Gateway、设备或其他外部副作用。
- 是否 stage、commit、push，以及提交哈希。
- 是否使用 Subagent，以及其任务和实际影响。

如果当前阶段已经完成，不要在汇总后继续下一阶段。可以提出下一步建议，但不得未经用户确认自动执行。
