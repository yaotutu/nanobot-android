# NanobotKT UI Rules

> 状态：v0.4（2026-12-11）

## 1. 规范边界

NanobotKT 是 Nanobot 官方体验的 Android 原生客户端。**官方 Nanobot WebUI（`/Users/yaotutu/Desktop/code/nanobot/webui/src/`）是色彩、材质、圆角/描边比例、图标语义与组件布局的第一参考源（WebUI First）**——原版已有的页面和交互模式不再另起炉灶自造一套设计，Android 端通过原生 Jetpack Compose + Material 3 能力落地，并在手机窄屏适配、48dp 触控目标、Edge-to-Edge、系统返回与软键盘行为上遵循 Android 原生规范（参见 [Google Material](https://m3.material.io/) 与 [Compose Material Design 3 指南](https://developer.android.com/develop/ui/compose/designsystems/material3)）。

功能取舍、Gateway 能力边界与上游源码入口见 [工程协作规范 §3.1](../AGENTS.md#31-移动端产品与实现边界)。Settings 优先帮助用户查看连接状态和调整常用选项，低频高级配置仍优先由 WebUI 提供。

## 2. 产品视觉方向

NanobotKT 对齐官方 WebUI 的 **清透中性基底 + Nanobot 暖橙品牌活力** 视觉方向：

- **整体气质**：参考 `webui/src/styles/tokens.css`，坚持**大面积中性克制、小面积品牌点睛**——浅色下采用纯净白主画布与清爽微冷中性雪灰辅助面，深色下采用干净通透的中性炭灰；仅将 **Nanobot 品牌暖橙**（`#D46212` / `#F4A949`）用于发送按钮、开关、未读提示及全彩猫脸等小面积聚焦元素，搭配 WebUI 翠绿状态色与青绿链接点缀。
- Chat 以内容阅读为中心，系统活动不得压过正式回答；用户消息气泡与侧栏常用按钮保持清透中性灰阶（`surfaceContainer` / `secondaryContainer`）配合细描边，绝不大面积染黄或染棕。
- Settings 是清晰的系统面板，正常状态保持低强调，异常状态才提升视觉权重。
- 会话列表是高效切换器，优先保证扫描速度和首屏信息量。
- Apps、Skills、Automations、Channels、Security、Workspaces 使用统一的能力列表与配置语言，避免工程后台感。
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
- **主色与强调**：放弃旧版自造冷钴蓝和单调纯黑方案，使用 Nanobot 品牌暖橙作为小面积交互点睛主色（Light `#D46212` / Dark `#F4A949`），用户气泡、侧栏选中与新建按钮均保持清透中性表面（`surfaceContainer` / `secondaryContainer`）；`tertiary` 承载 WebUI 青绿点缀（Light `#1E757F` / Dark `#91D6DE`）；内容链接与行内引用统一由 `NanobotThemeDefaults.contentColors` 提供（青绿链接 Light `#207781` / Dark `#91D6DE`、行内高亮 Light `#AD450B` / Dark `#EF8E30`）。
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

### Settings

- 宽窗使用设置分类与详情双栏，分别滚动，返回时退出设置；左栏导航直接落在 `surfaceContainerLow` 上并用圆角胶囊选中态区分，右栏内容使用 `NanobotGroupedSurface`（`surfaceContainerLowest`、`24.dp` 圆角）形成 Android 16 Expressive 分组层次，移除生硬的垂直分割线。
- 窄窗保留首页进入详情的单栏路径，同样使用 `surfaceContainerLow` 画布 + `NanobotGroupedSurface` 分组容器。用浅色、深色和窄窗大字体的整页截图验收。
- Gateway 使用紧凑状态摘要容器（`24.dp` 圆角、`surfaceContainerLowest`），不作为 Hero Banner。
- 普通入口使用平面 Navigation Row；不嵌套多层带色卡片，也不为每行普通图标添加彩色方形底框。
- “管理”是主要入口；“重新连接”是低频恢复操作，正常连接时保持较低强调。

### Conversation Sheet

- 搜索和标题区域保持紧凑，搜索栏使用高亮圆形胶囊悬浮在 `surfaceContainerLow` 侧栏上，列表承担主要高度。
- 会话摘要默认一行，Workspace 标签使用轻量胶囊元数据区分；选中态使用 `20.dp` 圆角 `secondaryContainer` 胶囊，宽窗双栏通过侧栏 `surfaceContainerLow` 与聊天区圆角 `surface` 自然分界。
- 置顶、运行、未读和更多操作使用轻量元数据，不挤压标题。

### Chat

- Assistant 内容保持平面阅读流（`720.dp` 最大阅读列宽）；用户内容使用清透中性 `surfaceContainer` 容器与 `18.dp` 对称圆角细描边（不做大面积暖橙/米黄染底）。
- 输入区采用悬浮圆角胶囊（`28.dp`）与可动画切换的主操作按钮。
- Markdown 标题属于消息内容，不得强于页面标题；链接使用青绿 `contentColors.link`（`#207781` / `#91D6DE`），代码块使用 `16.dp` 圆角 `surfaceContainerLow` 容器与轻描边。
- Agent Activity 完成后降低视觉权重，与正式回答保持清晰区分，展开/收起使用平滑弹簧动效。

### Capability Pages

- Apps、Skills、Automations、Channels 等默认使用平面列表，不为每个条目套 `ElevatedCard`。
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
