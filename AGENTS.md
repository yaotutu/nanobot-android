# NanobotKT 开发手册

本手册适用于 NanobotKT Android 客户端。macOS 工作区为 `/Users/yaotutu/Desktop/code/nanobotkt`，Windows 同步工作区为 `C:\Users\Administrator\AndroidStudioProjects\nanobotkt`。同级 Nanobot 服务端有独立的维护边界。

## 1. 最高优先级规则

以下规则由用户手工维护。除非用户明确要求，不要修改本节内容。

1. 所有新增或修改的代码都必须添加详细的中文注释。注释应重点说明状态转换、竞态保护、接口边界、错误处理和不直观的业务规则；不要只为显而易见的语句添加无意义注释。
2. NanobotKT 仅负责 Android 前端。开发和修复只修改本客户端仓库，禁止修改服务端代码。`/Users/yaotutu/Desktop/code/nanobot` 仅作为理解现有接口和行为的只读参考。使用现有接口在客户端实现需求；如果现有接口无法满足需求，先说明具体限制并与用户讨论方案。
3. NanobotKT 的客户端开发和真机验收统一连接独立 QA 实例 `http://192.168.55.195:8766/`，这是 Debug 和 Dev 构建的默认入口。正式 Release 构建默认使用 `http://192.168.55.195:8765/`，开发验收禁止使用正式实例。HTTP、Bootstrap 和 WebSocket 使用所选环境的同一个 WebUI 主机与端口，WebSocket 使用该实例下发的路径与令牌。QA 使用自己的引导密钥，密钥只通过应用配置录入。除非用户明确指定新地址，禁止使用 `127.0.0.1`、`localhost`、`10.0.2.2` 或服务端内部监听端口，禁止通过 `adb reverse` 绕过。验收设备若已有其他 Gateway 配置，先通过应用设置切换到 QA，禁止自动搬用其他实例的凭据。
4. 禁止过度设计。这里的“禁止过度设计”是指禁止没有真实问题支撑的预测式抽象、套层和框架化，不等于禁止重构。
5. 项目仍处于早期开发阶段，产品完成度较低，架构尚未冻结。发现明确的职责混乱、并发风险、生命周期漏洞、错误依赖方向或明显维护成本时，应积极重构，不要因为功能已经可用而保留已确认的结构问题。
6. 必要重构可以调整文件结构、模块内部职责、公开接口和跨模块组装方式；但必须有具体问题、清晰收益和匹配的验证，避免只为了形式统一、行数、设计模式或未来假设进行改造。
7. 所有的改动必须在平板（TB300FU / HGR496PP）上完成真实操作验收。必须按改动涉及的实际交互路径（如点击、输入、弹出停靠软键盘、滚动、页面切换等）逐项实机操作并核对截图或状态结果；不得用自动化测试、悬浮键盘假象或仅冷启动首页替代真实路径验收，未在平板完成实际验收前禁止宣称完成、提交或推送。

## 2. 接手任务

在编辑前确认工作区、分支、提交和上游：

```bash
git status --short
git branch --show-current
git log -1 --oneline --decorate
git rev-parse HEAD
git rev-parse origin/main
git branch -vv
```

- `dev` 用于日常开发和测试发布，`main` 是默认分支并用于正式发布。保留归属不明的文件和已有变更。
- `dev` 必须包含最新的 `main`。开始在 `dev` 开发或推送 `dev` 前，先执行 `git fetch origin main dev`，再用 `git merge-base --is-ancestor origin/main HEAD` 核对当前分支是否已包含远端主分支。若尚未包含，先将 `origin/main` 合并进 `dev`，有冲突时解决并验证后再继续。
- 按用户授权的范围完成实现、检查、真机验收和 Git 收尾。检查失败时先定位并复跑；只有范围、授权或外部条件需要用户决定时才暂停对应步骤。
- 改动集中在当前任务。确需协作时按文件划定写入范围，最终由主执行者核对实际改动和验证结果。

## 3. 产品与实现边界

### 3.1 移动端产品与实现边界

Android 优先支持 Gateway 连接、对话收发、实时回复与 Agent Activity、会话搜索和管理。Settings 首页聚焦连接、外观、应用更新和账户。低频管理与高级配置优先用官方 WebUI；现有管理模块随真实移动端入口维护。

先检查 Android 的入口、实现和测试。协议或业务行为不明确时，只读检查同级 Nanobot 上游。WebUI 可从 `webui/src/App.tsx`、`webui/src/lib/api.ts` 和 `webui/src/components/settings/` 开始；历史投影与输出协议可查 `nanobot/webui/transcript.py` 和 `nanobot/webui/outbound_wire.py`。以对应版本的源码和实际行为为准。

新增入口须有移动端使用场景和明确的 Gateway 支持。禁止伪造后端响应、认证、配置或成功状态。禁止添加官方参考中不存在的 Android Restart 和 assistant Retry/Regenerate 操作。

### 3.2 Android UI

- 修改前读 [UI 规则](docs/UI_RULES.md) 与项目级 `.agents/skills/` UI 技能组：视觉设计与评审用 [Impeccable](.agents/skills/impeccable/SKILL.md)，Compose M3E 规范用 [M3E](.agents/skills/m3e/SKILL.md)，自适应与边缘/键盘适配用 [Adaptive](.agents/skills/adaptive/SKILL.md) 与 [Edge-to-Edge](.agents/skills/edge-to-edge/SKILL.md)，动效与组件 API 用 [Compose Animations](.agents/skills/compose-animations/SKILL.md) 与 [Compose Component Design](.agents/skills/compose-component-design/SKILL.md)；导航专项可参考 [Android 移动设计技能](.codex/skills/mobile-android-design/SKILL.md)。用原生 Compose 实现，以现代 Google 原生 Material 3 Expressive 质感验收。
- 优先用标准 Material 3 组件。页面标题使用 TopAppBar 系列，系统栏 inset 交由 Scaffold 或所属容器；页面级搜索复用 `NanobotSearchBar`，局部筛选可用 OutlinedTextField。
- 窄屏表单优先填满可用宽度，宽屏必要时限制行长。检查浅深色、大字体、窄宽屏，以及触控、焦点、滚动、系统栏和返回。
- 用户可见静态文案和无障碍标签使用字符串资源，维护默认英文及仓库已有简体中文目录。服务端值、用户输入和调试文本按原语义处理。

## 4. 工程结构与关键路径

依赖方向为 `app → feature/* → core/*`，`app` 也可直接依赖 `core`。禁止反向依赖和跨 Feature 读取 UI 状态；共用能力优先使用最小契约，例如 `core:workspace-contract`。

| 位置 | 职责 |
| --- | --- |
| `app` | 组合根、全局状态、导航、Hilt 组装 |
| `core/model`、`core/network`、`core/transport`、`core/persistence` | 共享数据、Gateway HTTP、实时传输、持久化 |
| `core/designsystem` | 共享设计令牌与稳定的跨 Feature 界面组合 |
| `feature/auth`、`feature/chat`、`feature/sidebar` | 认证、聊天与时间线、会话列表与管理 |
| `feature/settings`、`feature/workspaces`、`feature/apps`、`feature/skills`、`feature/automations`、`feature/channels`、`feature/security` | 设置、更新和各自管理能力 |

Composable 渲染状态并转发事件，ViewModel 编排 UI，Repository 管数据、缓存和会话生命周期。网络、磁盘和实时副作用放在清晰的数据或业务边界。优先不可变模型、单向数据流和只读 `StateFlow`。Feature 专属绑定放在所属 `di/`，复杂 Feature 可按 `data/`、`domain/`、`ui/` 拆分，按实际职责建目录并使包名与之匹配。只把稳定且跨 Feature 的产品组合放入设计系统。

修改以下路径前先读实现和测试，写清状态契约或稳定复现，更新回归测试并在真机核对相关流程：

- **会话与导航**：首次发送、`reconcileSessionSelection`、`drafting-new-topic` guard、空 Sidebar 的恢复与会话管理。
- **草稿与队列**：入队原子性、会话隔离、队首认领、停止后暂停及重连核对。结果不确定时保留队首，从 Gateway 规范历史确认；禁止自动重发或跳过队首。
- **时间线**：旧快照、新版 Gateway 投影、流式与结束事件、附件和 Agent Activity。覆盖 HTTP 刷新、实时事件与进程恢复的交叠。
- **认证**：Root `SavedStateHandle`、认证范围变化及 logout 清理。阻止旧身份的缓存、草稿和在途回调进入新会话。
- **更新**：版本比较、渠道映射、Release 资源选择、下载和安装 Intent。

## 5. 验证与设备

先运行 `git diff --check`。按修改范围选择 Gradle 任务，使用 `sh gradlew … --console=plain`：

| 范围 | 对应任务 |
| --- | --- |
| App、Root | `:app:testDebugUnitTest :app:assembleDebug` |
| Chat | `:feature:chat:compileDebugKotlin :feature:chat:testDebugUnitTest` |
| Settings | `:feature:settings:compileDebugKotlin :feature:settings:testDebugUnitTest` |
| Workspaces | `:feature:workspaces:compileDebugKotlin :feature:workspaces:testDebugUnitTest` |
| 其他 Feature 或 Core | 对应模块的 `compileDebugKotlin` 与 `testDebugUnitTest` |

每轮修改都要用当前工作区构建 Debug APK，在 USB 平板 **TB300FU / HGR496PP** 验收。纯文档至少验证安装、启动和预期首屏；行为修改需实际操作受影响路径。其他设备、模拟器、直接调用 Gateway 或旧 APK 均不能替代。

平板是开发验收设备。每轮验收结束后，保留并运行当前工作区构建的最新 Debug 包，有可展示的改动时停在对应页面，方便用户直接查看和复验。除非用户明确要求，不得在收尾时卸载验收包或切回旧版本。

```bash
adb -s HGR496PP get-state
adb -s HGR496PP shell getprop ro.product.model
sh gradlew :app:assembleDebug --console=plain
adb -s HGR496PP install -r app/build/outputs/apk/debug/app-universal-debug.apk
adb -s HGR496PP shell am start -W -n com.nanobot.android.debug/com.nanobot.android.MainActivity
```

- 验收前写清入口、前置条件、步骤和预期。核对包名 `com.nanobot.android.debug`、目标地址及受影响的 UI，检查崩溃、ANR、Force Finish 和异常进程死亡。
- 为 Android 真机验收创建并复用一个专用会话，标题固定为「NanobotKT QA」。Codex 发出的所有测试消息、附件、重试和队列发送均只允许在该会话中进行。首次必须从「新建会话」进入，经确认没有已选中的会话且时间线为空后才可发送首条测试消息。发送后核对新增的会话标识和测试消息再命名，后续用会话标识与首条测试消息核对归属，标题相同不能作为依据。已有历史消息或归属无法确认时，禁止沿用或改名。重命名、归档和删除等验收操作也只针对专用测试会话。用户的其他会话仅可只读查看，禁止发送或修改。
- 端到端消息必须从平板发出，并在同一时间线确认发送与回复。进程恢复先回 HOME，再用 `adb -s HGR496PP shell am kill com.nanobot.android.debug`，核对旧 PID 消失、新 PID 出现及 `LaunchState: COLD`。
- 优先使用只读导航与本地操作。真实 Gateway、Provider、渠道或 Automation 写入只做已授权的动作，记录实际影响。证据脱敏后留在仓库外，历史专项参考 [SMOKE_TEST.md](docs/SMOKE_TEST.md)。
- 平板不可用、安装失败或验收未通过时，报告具体缺口，暂停暂存、提交和推送。

## 6. 提交与发布

常规开发按 **验证 → 暂存 → 提交 → 推送** 收尾。只暂存本轮验证通过的文件，提交前检查 `git diff --cached --stat` 与 `git diff --cached --check`，提交后核对工作区和提交哈希。每次代码整理并提交后，必须立即普通推送到当前分支对应的远端分支 并核对远端提交，无需另行确认。「整理代码」「提交」均按完整流程收尾，除非用户明确要求只提交到本地或暂缓推送。推送前核对待推送历史，上游不明、含归属不明的提交或远端拒绝时报告具体阻塞。

### 推送前硬性检查

- 每个本地 Git checkout 首次使用时执行 `git config --local core.hooksPath .githooks`。推送必须通过版本库自带的 `pre-push`，禁止用 `--no-verify` 或临时改配置绕过。
- 真机验收后、推送前，以干净工作区中的待推送提交执行完整 JVM 单测和目标发布变体的 lint。推向 `main` 使用 `Release`，其他目标使用 `Dev`。任一步失败即中止推送，修复后重新验证。Debug 构建和模块抽测不能替代这道检查。
- 单测和 lint 由 `scripts/check-release.sh` 提供统一入口，发布工作流调用同一脚本。推送钩子只做检查，发布 APK 的打包、签名与上传由 Actions 执行；真机验收用的 Debug 构建按任务范围单独运行。

未经明确授权，禁止 reset、覆盖式 checkout、clean、递归删除或移动未知目录、改写历史、强推、创建 PR 或删除远端分支。凭据、令牌、Cookie、会话信息、Provider Key、私钥和真实用户数据不得进入代码、日志、截图、测试产物或提交；APK、缓存和临时文件也不入库。

推送 `dev` 或 `main` 即触发 [自动构建与发布](docs/RELEASE.md)。Actions 共用递增版本序列，分别发布测试版和正式版。使用稳定签名，禁止分发 Debug APK。发布失败时重跑原 workflow 或提交修复后重新推送。

## 7. 交付汇总

说明交付结果、修改范围、实际运行的检查和真机路径，以及未验证项与阻塞。附适用的脱敏证据路径，注明 Gateway 或设备副作用、工作区状态和 Git 收尾结果。按用户指定的阶段交付。
