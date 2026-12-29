# NanobotKT UI Rules

> 状态：v0.4（2026-12-11）

## 1. 规范边界

NanobotKT 是 Nanobot 官方体验的 Android 原生客户端。**官方 Nanobot WebUI（`/Users/yaotutu/Desktop/code/nanobot/webui/src/`）是色彩、材质、圆角/描边比例、图标语义与组件布局的第一参考源（WebUI First）**——原版已有的页面和交互模式不再另起炉灶自造一套设计，Android 端通过原生 Jetpack Compose + Material 3 能力落地，并在手机窄屏适配、48dp 触控目标、Edge-to-Edge、系统返回与软键盘行为上遵循 Android 原生规范（参见 [Google Material](https://m3.material.io/) 与 [Compose Material Design 3 指南](https://developer.android.com/develop/ui/compose/designsystems/material3)）。

功能取舍、Gateway 能力边界与上游源码入口见 [工程协作规范 §3.1](../AGENTS.md#31-移动端产品与实现边界)。Settings 优先帮助用户查看连接状态和调整常用选项，低频高级配置仍优先由 WebUI 提供。

## 2. 产品视觉方向

NanobotKT 对齐官方 WebUI 的 **清透中性基底 + Nanobot 暖橙品牌活力** 视觉方向：

- **整体气质**：参考 `webui/src/styles/tokens.css`，坚持**大面积中性克制、小面积品牌点睛**——浅色下采用纯净白主画布与清爽微冷中性雪灰辅助面，深色下采用干净通透的中性炭灰；仅将 **Nanobot 品牌暖橙**（`#D46212` / `#F4A949`）用于发送箭头、未读点等小面积聚焦元素，搭配 WebUI 翠绿状态色与青绿链接点缀。
- Chat 以内容阅读为中心，系统活动不得压过正式回答；用户消息气泡与侧栏常用按钮保持清透中性灰阶（`surfaceContainer` / `secondaryContainer`）配合细描边，绝不大面积染黄或染棕。
- Settings 是清晰的系统面板，正常状态保持低强调，异常状态才提升视觉权重。
- 会话列表是高效切换器，优先保证扫描速度和首屏信息量。
- 工作区选择与会话自动化使用统一的列表与状态表达，低频高级配置交由 Gateway WebUI。
- 层级优先通过排版、留白、对齐、中性灰阶对比与轻描边建立，不通过重复 Card 或重阴影堆叠建立。

### 原生与一致性验收

- **排版和间距**。用标题、正文和元数据的字阶、字重（Display/Headline/Title/LabelLarge 使用 SemiBold）、行高与留白建立优先级。聊天按问答轮次组织阅读节奏，宽窗限制阅读列宽（`720.dp`），大字体允许换行，并保持主要操作可见。
- **色彩和形状**。通过五级清透中性 Surface Container 色阶区分导航底板（`surfaceContainerLow` 雪灰 `#F6F6F8` / 深炭灰 `#25262B`）、阅读画布（`surface` 纯白 `#FFFFFF` / 炭灰 `#1E1F22`）、分组卡片与输入/交互容器。浅色、深色及可选动态色下均检查对比度。
- **组件和反馈**。优先使用标准 Material 3 组件承载原生触控和反馈，使用 `NanobotMotion` 统一弹簧物理（Spatial 允许轻微过冲，Effects 临界阻尼无闪烁）。验证按下、聚焦、选中、处理中、失败与恢复反馈，并尊重系统动画设置。
- **自适应和无障碍**。同一任务在窄窗和宽窗保持操作路径清楚，覆盖键盘弹出、滚动、系统返回、窗口切换和草稿保留。检查 48dp 触控目标、TalkBack 标签和选中态、焦点顺序与大字体内容可达性。
- **按页面验收**。对照官方 WebUI 核对页面结构与色阶，评审加载、空态、成功与失败路径，记录实际截图、操作步骤和未验证项。

## 3. Theme 选择

- 默认使用对齐官方 Nanobot WebUI（`tokens.css`）的固定中性色方案，保证跨设备视觉还原度与验证稳定性；彻底弃用旧版自造的冷钴蓝主题。
- Dynamic Color 保留为显式可选能力，不作为默认值。
- **主色与强调**。Material 3 的主色、次色、第三色均使用中性角色。普通按钮、开关、单选和输入焦点共用这些默认值，依靠填充、描边和前景对比区分优先级。发送箭头和未读点显式使用 `NanobotThemeDefaults.brandAccent`（浅色 `#D46212`，深色 `#F4A949`）；连接、警告和失败使用各自的语义状态色，链接、行内引用和语法使用 `contentColors`。
- **中性表面阶梯**：放弃冷蓝灰与偏黄米灰，浅色使用纯白主画布 + 清透雪灰侧栏/容器（`#F6F6F8`、`#F0F1F4`、`#EBECEF`、`#E3E4E8`），深色使用通透中性炭灰阶梯（`#1E1F22`、`#25262B`、`#2C2E33`、`#32343A`、`#3D4047`）。
- Shape 使用 Material 3 Expressive 形状角色（含 `28.dp` `extraLarge`、分组面板 `24.dp`、普通卡片 `12.dp–16.dp`），结合组件分组与状态建立对比。
- 正文使用系统无衬线字体；中文正文降低不必要的字距，长回答通过行高和段落间距组织。

## 4. 业务状态映射

| Nanobot 状态 | 产品语义 | 默认表达 |
| --- | --- | --- |
| Gateway 已连接、能力可用 | Success | 翠绿点缀或小型状态文字，不使用大面积强色容器 |
| Agent/Automation 运行中 | Active | 暖琥珀橙（`statusColors.warningContainer` / `onWarningContainer`）与克制进度动画 |
| 正在连接、等待配置 | Warning | 琥珀警告状态文字或状态标识 |
| 断开、失败、校验错误 | Error | `error` 语义，并提供恢复路径 |
| 当前会话、当前 Workspace | Selected | 轻量清透中性 `secondaryContainer` 背景 |
| 已置顶、已归档、版本等元数据 | Neutral | 次级文字或小图标，不默认使用 Chip |

颜色不能成为状态的唯一表达；必须同时提供文字、图标或形状差异。

## 5. 组件分类

### A. 直接使用 Material 3

Button、IconButton、TextField、Checkbox、Switch、Dialog、Snackbar、TopAppBar、ModalBottomSheet、DropdownMenu、ProgressIndicator 等，在 Material 3 已完整覆盖需求时直接使用，不创建无产品语义的 `NanobotButton`、`NanobotSwitch` 等包装。

### B. Material 3 的固定产品组合

以下重复模式由 `core:designsystem` 提供统一组合：

- Section Header
- Grouped Surface
- Navigation Row
- Status Label
- Summary Surface
- Empty/Error State

这些组件只固定 NanobotKT 的内容层级、状态映射和间距，不重新实现 Material 3 的基础交互。

### C. Feature 专属业务组件

Chat Composer、User Message、Assistant Message、Agent Activity、Conversation Row、Gateway Summary 等保留在所属 Feature。只有跨 Feature 的稳定产品语义才进入 `core:designsystem`，禁止为了统一命名上移所有业务组件。

## 6. 页面组合规则

- 会话栏、聊天、设置使用相同的单行顶栏高度与字号适配规则，系统栏边距由各自容器管理。聊天在会话详情按钮旁显示连接状态，连接中和重连用琥珀色文字，异常和离线用错误色文字，状态恢复时收起。提示限为单行，完整状态由会话详情提供。
- 聊天正文、输入区与设置内容使用主题的 `spacing.md` 页面边距，切换显示密度时同步调整。

### Settings

- Settings 主画布与标题栏使用 `surface`，分组统一使用 `surfaceContainerLow` 和 `24.dp` 圆角。宽窗分类与详情独立滚动，左栏选中项与分组共用底色，使用 `12.dp` 圆角和半粗标题区分；返回时退出设置。
- 窄窗保留首页进入详情的单栏路径，沿用这两级中性表面。用浅色、深色和窄窗大字体的整页截图验收。
- Gateway 摘要沿用同一分组底色。正常连接只用绿色圆点作强调，状态文字用中性说明色；管理与版本检查使用中性描边按钮。
- 外观页的开关和单选使用中性表面与前景色。开关以滑块位置和轨道填充区分状态，单选以圆心和选中语义区分当前值。
- 普通入口使用平面 Navigation Row；不嵌套多层带色卡片，也不为每行普通图标添加彩色方形底框。
- “管理”是主要入口；“重新连接”是低频恢复操作，正常连接时保持较低强调。
- 设备离线优先于 Gateway 状态，管理页提示恢复设备网络，联网后再由实际连接状态决定是否提供重连。聊天的会话详情展示完整连接状态，离线或断开时可从状态行打开 Gateway 设置，返回时保留会话与草稿。
- 应用更新先展示版本、检查结果或下载状态，渠道和 Token 设置排在后面。检查、下载期间可以关闭窗口并在设置中继续查看进度，启动系统安装器期间保留窗口。

### Conversation Sheet

- 搜索和标题区域保持紧凑，搜索栏使用高亮圆形胶囊置于 `surfaceContainerLow` 侧栏上，列表承担主要高度。从顶栏放大镜打开搜索时直接聚焦，恢复筛选时显示已有关键词。搜索框末尾始终保留关闭入口，已有关键词时同时清空关键词并恢复完整列表。
- 普通会话行显示单行名称，搜索结果可在名称下显示一行工作区或消息摘要，便于辨认匹配项。行的最小触控高度为 `48.dp`，标题优先使用手动改名或服务端标题，缺失时显示本地化的「未命名会话」。名称右侧用低强调文字显示最近活动，依次使用分钟、小时、天与周，超过四周用本地化日期。时间统一靠右对齐。
- 选中态使用 `12.dp` 圆角的中性 `secondaryContainer`，未读圆点使用行首留白，已读和未读标题沿同一列对齐。置顶会话排在顶部，标题之后显示中性细线图钉，顶部组下方保留细分隔线。
- 会话行长按打开管理菜单。普通会话短按进入聊天，归档会话短按也可打开菜单，方便恢复。

### Chat

- Assistant 内容保持平面阅读流（`720.dp` 最大阅读列宽）；用户内容使用清透中性 `surfaceContainer` 容器与 `18.dp` 对称圆角细描边（不做大面积暖橙/米黄染底）。
- 输入区采用悬浮圆角胶囊（`28.dp`）与可动画切换的主操作按钮。
- `+` 菜单中的「命令」和空输入框键入的首个 `/` 共用命令面板。面板在当前聊天区居中，遮罩只覆盖聊天区。切换会话时关闭面板。打开时收起键盘，只有命令列表滚动。最近点选过的命令从新到旧排在最上方，其余按命令名的字母顺序排列。取消保留草稿，选中命令只填入草稿，支持参数的命令接着打开键盘。
- Markdown 标题属于消息内容，不得强于页面标题；章节上方留白多于标题与正文之间，连续列表项保持紧凑。链接使用青绿 `contentColors.link`（`#207781` / `#91D6DE`），代码块使用 `16.dp` 圆角 `surfaceContainerLow` 容器与轻描边，支持横向滚动与完整复制。
- 聊天右上角的会话详情提供「模型」入口，打开选择器时刷新当前 Gateway 的预设，待 Gateway 确认后更新当前会话。提供商、凭据和模型调用顺序由 Gateway WebUI 管理。
- Agent Activity 完成后使用紧凑状态摘要，保留明确的记录入口，与正式回答保持层级区分。展开/收起使用平滑弹簧动效。
- 草稿栏始终显示已就绪的附件数量；全部附件可横向浏览和逐一移除，编码中的附件单独显示进度。
- 可修正的输入限制和待确认的送达结果使用提示色与礼貌播报。真正失败时保留错误提示，送达结果不确定时不增加重发入口。
- 聊天页右侧会话胶囊在有可切换会话时显示，名单为空或打开会话抽屉时隐藏。软键盘弹出后胶囊和手动名单避让键盘；仅在阅读期间自动预览新增未读，输入或隐藏期间的消息累计为计数。手动名单由固定、最近使用和未读会话合成，行内显示未读和运行状态，展开时保持已显示条目的相对顺序。同一会话只出现一次，可从会话行的更多菜单或「会话快捷切换」设置固定。最近使用按实际打开的会话记录，并随当前 Gateway 身份在本机保留。

### Capability Pages

- 工作区候选和会话自动化默认使用平面列表，避免嵌套卡片。
- 列表条目只有一个主要操作时可以直接使用 Button 或 Switch；存在多个次级操作时使用 `IconButton` + `DropdownMenu`，不要在尾部横向或纵向堆叠按钮。
- 状态优先使用统一 Status Label；FilterChip 只用于筛选。互斥配置优先使用 `SingleChoiceSegmentedButtonRow`，不要用多个 FilterChip 模拟单选。
- Loading、Empty、Error 必须是不同状态；错误状态提供恢复入口。

## 7. 禁止事项与例外

### MUST

- Feature 不得定义新的品牌色、全局 Shape 等级或全局排版等级。
- Nanobot 业务状态必须映射到统一产品语义。
- 新页面优先使用已有 Material 组件、产品组合和页面模式。
- 新增跨 Feature 组件时必须说明 Material 3 或已有组合为什么不足。

### SHOULD NOT

- 不为 Material 3 基础组件增加无语义包装。
- 不使用多层带色 Card 嵌套。
- 不把品牌色用于全部状态和全部图标背景。
- 不为了“AI 感”默认增加渐变、发光或高 Elevation。
- 不创建带大量 Boolean 参数的万能组件。

真实产品需求允许例外，但应有明确理由；稳定的跨页面例外需要回写本文，单一 Feature 的业务例外保留在所属模块。

## 8. 当前实现映射

| 产品模式 | 当前落地 |
| --- | --- |
| Settings Section | `SettingsGroup` 使用 Section Header + `NanobotGroupedSurface`（宽窗左栏导航除外） |
| Settings Entry | `SettingsRow` 复用 Navigation Row；Provider 标识保留 Feature 扩展 |
| Gateway Summary | 保留为 Settings 专属紧凑摘要，不再使用 Hero Card |
| Conversation Row | 保留为 Chat 专属紧凑 Selectable Row |
| Capability List | Apps、Skills、Automations、Channels 使用平面列表或 Navigation Row |
| Status | Success、Warning、Active、Error、Neutral 使用统一业务语义 |
| Page State | Apps、Skills、Automations、Channels、Security、Workspaces 复用 Empty/Error State |

## 9. 规范落地顺序

1. 先盘点页面调用，把需求分为 Material 3 基础组件、跨 Feature 产品组合和 Feature 专属组件。
2. 先统一调用方式：重复产品模式必须收敛到已有组合，禁止在各页面分别调颜色和圆角“修好看”。
3. 再统一 Theme：颜色、Typography、Shape 和状态扩展只在 `core:designsystem` 调整，由统一组件调用自然传播。
4. 最后进行 Light/Dark、关键页面和真实状态视觉验证；发现问题优先修正规则或组合，而不是添加页面私有补丁。
5. 新增稳定的非 Material 规则时先更新本文，再修改组件；单一业务例外只留在所属 Feature，并写明原因。

## 10. 新页面检查清单

1. 页面服务于哪项手机高频任务？真实 Gateway/API 是否支持该任务？
2. 页面是否可以使用现有 Material 3 组件直接完成？
3. 页面属于 Chat、Settings、Conversation、Capability List 或 Configuration Detail 中哪一种模式？
4. 是否复用了已有状态语义与产品组合？
5. 是否新增了 Feature 私有颜色、Shape、排版或任意间距？
6. Loading、Empty、Error 和正常内容是否明确区分？
7. 如果新增组件，它是跨 Feature 稳定语义还是 Feature 专属业务组件？
8. Light、Dark、大字体和紧凑密度下是否仍然可读？
