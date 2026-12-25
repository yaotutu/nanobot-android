# Generic Attachments Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 适配现有 Nanobot Gateway，先完成客户端通用文件传输，再叠加图片、视频、文档和系统打开等类型适配。

**Architecture:** 客户端使用现有 Gateway 的上传引用和 `media_urls` 协议。底层统一传输文件字节和附件引用，类型只影响预览、播放、打开和分享适配。未知文件也进入通用上传链路，最终由现有 Gateway 接受或拒绝。Android 使用统一的 `AttachmentDescriptor` 表示回执、实时媒体和历史媒体。

**Tech Stack:** Kotlin、Jetpack Compose、OkHttp、kotlinx.serialization、Android `DownloadManager`、Nanobot WebSocket/HTTP attachment API。

**Spec:** [通用附件能力规格](../specs/generic-attachments.md)

## Global Constraints

- 只修改 NanobotKT Android 仓库。Nanobot 服务端仓库只能作为只读协议参考，客户端适配现有接口和实际返回结果。
- 所有新增或修改代码添加有业务价值的中文注释，说明协议边界、状态转换、竞态保护和错误处理。
- QA 验收使用 `http://192.168.55.195:8766/` 和 TB300FU / HGR496PP，不能使用本地地址或模拟器替代。
- 真机验收必须使用专用会话「NanobotKT QA」，所有测试消息和附件只在这个会话中发送。
- 现有 Gateway 的上传响应、错误和媒体回执是客户端唯一真相，客户端不得伪造服务端成功状态。
- 不伪造 Gateway 响应，不在客户端新增服务端没有提供的成功状态。
- 未知文件按原始字节进入现有上传接口，仍继续执行客户端已知的数量、单文件和总大小限制，服务端拒绝时显示失败。

## Review Focus

- 未知 MIME 和无扩展名二进制文件应进入通用上传链路，服务端拒绝时客户端显示明确失败。测试由 QA 二进制文件发送覆盖。
- 上传回执早于时间线刷新时，普通文件不能被本地 optimistic 清理。测试由时间线状态单测覆盖。
- 同一消息混合图片、视频和普通文件时，返回媒体顺序必须与上传顺序一致。测试由回执映射单测覆盖。
- Agent 发送工作区外部文件时，路径权限和签名失败必须明确返回错误。测试由服务端契约测试和 Android 不可用状态测试覆盖。
- 文件没有系统处理器或签名 URL 过期时，下载入口仍可用或显示明确失败。测试由下载处理器单测、仪器测试和真机路径覆盖。

## 文件结构与职责

### Android 客户端

- Modify `core/model/src/main/java/com/nanobot/android/core/model/ChatModels.kt` 统一附件描述、上传回执和实时消息字段。
- Modify `core/transport/src/main/java/com/nanobot/android/core/transport/AttachmentUploader.kt` 保留 MIME、文件名、大小和上传失败原因。
- Modify `core/transport/src/main/java/com/nanobot/android/core/transport/NanobotTransport.kt` 保证上传引用与当前 WebSocket 连接代次绑定。
- Modify `feature/chat/src/main/java/com/nanobot/android/feature/chat/media/AttachmentPolicy.kt` 和 `AttachmentEncoder.kt` 对齐 Gateway 能力，支持未知类型的受限二进制上传。
- Modify `feature/chat/src/main/java/com/nanobot/android/feature/chat/timeline/ChatTimelineState.kt`、`ChatStreamFold.kt` 和 `ChatThreadProjection.kt` 统一处理所有附件类型和回执顺序。
- Modify `feature/chat/src/main/java/com/nanobot/android/feature/chat/data/DefaultChatRepository.kt` 处理附件上传、回执、历史刷新和失败恢复的生命周期。
- Create `feature/chat/src/main/java/com/nanobot/android/feature/chat/media/AttachmentFileActions.kt`，集中实现下载、系统打开和分享，避免 Composable 直接把远程 URL 交给外部应用。
- Modify `feature/chat/src/main/java/com/nanobot/android/feature/chat/media/MessageMediaBlock.kt` 和相关字符串资源，显示统一附件卡片、状态和操作入口。

### 服务端协议边界

- Nanobot 服务端仓库只作为只读参考，NanobotKT 不修改也不要求服务端变更。
- 客户端兼容现有上传引用、错误和 `media_urls` 字段，字段缺失时保留旧协议兼容行为。

### 测试

- Modify `core/model/src/test/java/com/nanobot/android/core/model/ChatWireContractTest.kt`。
- Modify `feature/chat/src/test/java/com/nanobot/android/feature/chat/AttachmentPolicyTest.kt`、`ChatViewModelTest.kt`、`DefaultChatRepositoryTest.kt`、`ChatTimelineReducerTest.kt` 和 `ChatStreamFoldTest.kt`。
- Create `feature/chat/src/test/java/com/nanobot/android/feature/chat/AttachmentDescriptorTest.kt`。
- Create `feature/chat/src/androidTest/java/com/nanobot/android/feature/chat/AttachmentFileActionsUiTest.kt`。

## Task 1: Map the existing Gateway attachment protocol before Android implementation

**Files:**
- Read the existing Nanobot server protocol as a reference.
- Modify only `core/model/.../ChatModels.kt` and `core/model/.../ChatWireContractTest.kt` in this repository.

**Interfaces:**
- Upload response `UploadedMedia` keeps `reference`, `name`, and adds `mime` and `size` when available.
- Live and historical media uses `AttachmentDescriptor { kind, url, name, mime, size, document? }`.
- Attachment order is preserved across upload, acceptance, broadcast, history and replay.
- Client sends the existing upload reference protocol and treats the Gateway response or rejection as the source of truth.

- [ ] **Step 1: Record the protocol examples**
  - Add examples for image, document, video and unknown binary upload.
  - Add examples for Agent-to-WebUI outgoing attachments and per-item failure.
- [ ] **Step 2: Verify the QA Gateway contract**
  - Use the existing QA instance behavior and read-only source inspection to record response fields and limits.
- [ ] **Step 3: Pin compatibility behavior**
  - Treat missing fields as absent metadata and surface existing Gateway rejection responses without inventing a success state.

## Task 2: Introduce the unified Android attachment model

**Files:**
- Modify `core/model/.../ChatModels.kt`.
- Modify `core/model/.../ChatWireContractTest.kt`.
- Create `feature/chat/.../AttachmentDescriptorTest.kt`.

**Interfaces:**
- `AttachmentDescriptor(kind: String, url: String?, name: String?, mime: String?, size: Long?, document: String?)`.
- `UploadedMedia(reference: String, name: String?, mime: String?, size: Long?)`.
- `MessageAccepted.mediaUrls` and `InboundEvent.Message.mediaUrls` use `List<AttachmentDescriptor>?`.
- `UiMediaAttachment` carries the descriptor fields and keeps `localPreviewUrl` transient for image-only local fallback.

- [ ] **Step 1: Write contract tests**
  - Decode mixed media descriptors with unknown fields preserved through the known fields.
  - Verify missing `mime`, `size`, `kind` and `document` remain compatible with old Gateway payloads.
- [ ] **Step 2: Implement the serializable models**
  - Keep old `UiImage` decoding only as a compatibility adapter for historical payloads.
- [ ] **Step 3: Run the model tests**
  - Run `sh gradlew :core:model:testDebugUnitTest --console=plain`.
  - Expected result is PASS.
- [ ] **Step 4: Commit the model contract**
  - Commit only the model and contract test files after the test passes.

## Task 3: Build the generic byte-transfer layer on the existing upload interface

**Files:**
- Modify `feature/chat/.../media/AttachmentPolicy.kt`.
- Modify `feature/chat/.../media/AttachmentEncoder.kt`.
- Modify `core/transport/.../AttachmentUploader.kt`.
- Modify related attachment rejection strings and tests.

**Interfaces:**
- `AttachmentEncoder.encode(uri, maxFileBytes)` returns an attachment with original display name, normalized MIME, byte size and outbound data.
- Unknown MIME falls back to `application/octet-stream` and sends the raw bytes to the existing upload endpoint. The Gateway response decides whether it is accepted.
- Existing image normalization remains image-specific. Documents and binaries keep original bytes.

- [ ] **Step 1: Add failing policy tests**
  - Cover a `.bin` file with `application/octet-stream`.
  - Cover a file without an extension whose provider reports a valid supported MIME.
  - Cover rejected MIME, per-file overflow, total overflow and empty file.
- [ ] **Step 2: Implement policy alignment**
  - Keep known image, video and document mappings as display adapters only. The upload endpoint remains the final authority for acceptance.
  - Preserve the existing maximum count and byte limits.
- [ ] **Step 3: Add upload metadata assertions**
  - Verify the upload request sends the exact MIME, filename and bytes.
  - Verify malformed server responses and non-success status become actionable local errors.
- [ ] **Step 4: Run tests**
  - Run `sh gradlew :feature:chat:testDebugUnitTest :core:transport:testDebugUnitTest --console=plain`.
- [ ] **Step 5: Commit the upload policy**
  - Commit only the policy, encoder, uploader and their tests after the test passes.

## Task 4: Reconcile every transferred attachment through acceptance and history

**Files:**
- Modify `feature/chat/.../timeline/ChatTimelineState.kt`.
- Modify `feature/chat/.../timeline/ChatStreamFold.kt`.
- Modify `feature/chat/.../timeline/ChatThreadProjection.kt`.
- Modify `feature/chat/.../data/DefaultChatRepository.kt`.
- Modify `feature/chat/.../data/OutgoingChatMessage.kt` if the local descriptor needs the new fields.

**Interfaces:**
- `applyAcceptedMediaDescriptors(turnId, descriptors)` updates every local attachment by position.
- Image descriptors preserve `localPreviewUrl`. File and video descriptors use the signed URL directly.
- `finishLocalTurn` does not remove an attachment before canonical history or an explicit failure state takes ownership.

- [ ] **Step 1: Add failing timeline tests**
  - Mixed image, PDF and unknown binary descriptors update in the original order.
  - A `turn_end` before history refresh keeps all attachments visible.
  - A history refresh removes only the matching optimistic turn.
  - A missing descriptor keeps the local item with an explicit pending or unavailable state.
- [ ] **Step 2: Replace image-only acceptance logic**
  - Remove the image-only branch and use `AttachmentDescriptor` for all kinds.
- [ ] **Step 3: Guard stale acknowledgements**
  - Keep current turn, session and connection-generation checks before applying descriptors.
- [ ] **Step 4: Run the timeline and repository tests**
  - Run `sh gradlew :feature:chat:testDebugUnitTest --console=plain`.
- [ ] **Step 5: Commit the timeline reconciliation**
  - Commit only the timeline, repository and related tests after the test passes.

## Task 5: Add type-specific presentation on top of generic transfer

**Files:**
- Create `feature/chat/src/main/java/com/nanobot/android/feature/chat/media/AttachmentFileActions.kt`.
- Modify `feature/chat/src/main/java/com/nanobot/android/feature/chat/media/MessageMediaBlock.kt`.
- Modify chat string resources.
- Create `feature/chat/src/androidTest/java/com/nanobot/android/feature/chat/AttachmentFileActionsUiTest.kt`.

**Interfaces:**
- `sealed interface AttachmentActionState` has `Opened`, `DownloadQueued`, `Unavailable`, and `Failed` states.
- `AttachmentFileActions.openOrDownload(descriptor: AttachmentDescriptor, context: Context): AttachmentActionState` downloads to an app-controlled local URI and launches `ACTION_VIEW` with a content URI when possible.
- `AttachmentFileActions.share(descriptor: AttachmentDescriptor, context: Context): AttachmentActionState` shares the downloaded content URI.
- The card exposes download/save and share actions for ordinary files. Images and videos keep their dedicated preview/player actions.

- [ ] **Step 1: Add UI tests for file states**
  - A file with a URL displays name, type and available actions.
  - A file with no URL displays unavailable state and no false click action.
  - A file with no registered system handler still has a download action.
- [ ] **Step 2: Implement download and open flow**
  - Use the signed URL only for the download request.
  - Do not put Gateway tokens or credentials into an external Intent.
  - Use MIME from the descriptor and fall back to `application/octet-stream`.
- [ ] **Step 3: Update the attachment card**
  - Show file size when supplied.
  - Keep the card usable for long names and large text settings.
- [ ] **Step 4: Run Compose and instrumented tests**
  - Run `sh gradlew :feature:chat:testDebugUnitTest :feature:chat:connectedDebugAndroidTest --console=plain` with the test device available.
- [ ] **Step 5: Commit Android file actions**
  - Commit only the action handler, attachment card, resources and tests after the test passes.

## Task 6: Verify Agent-to-Android transfer on the existing WebUI protocol

**Files:**
- Modify client tests only in this repository.
- Use only existing Gateway behavior and client-side contract tests in this repository.

**Interfaces:**
- Agent `message.media` paths become signed `AttachmentDescriptor` entries when the existing WebUI message protocol provides them.
- Missing or inaccessible paths produce an explicit attachment failure event or an attachment entry with an unavailable state.
- The client never treats a raw server filesystem path as a public URL.

- [ ] **Step 1: Add a server-side contract test outside this repository**
  - Read the existing WebUI message behavior and verify the Android client consumes a signed URL when it is present.
  - A generic binary is tested as accepted or rejected according to the current Gateway response.
- [ ] **Step 2: Add Android stream-fold tests**
  - An assistant message with a file descriptor creates a file attachment card.
  - Multiple returned attachments retain order and names.
- [ ] **Step 3: Validate unavailable paths**
  - Confirm the server result and Android rendering both expose failure instead of silently dropping the attachment.
- [ ] **Step 4: Commit the egress integration tests**
  - Commit only the client contract tests after they pass.

## Task 7: End-to-end QA on the tablet

**Files:**
- No source files unless a verified defect is found.
- Store redacted screenshots and logs outside the repository.

- [ ] **Step 1: Build and install Debug**
  - Run `sh gradlew :app:assembleDebug --console=plain`.
  - Install on `HGR496PP` and verify the QA endpoint is `192.168.55.195:8766`.
- [ ] **Step 2: Test Android-to-Gateway uploads in `NanobotKT QA`**
  - Send a PNG, TXT, PDF and unknown binary.
  - Confirm upload, acceptance, local timeline, history refresh, session switch and process recovery.
- [ ] **Step 3: Test Agent-to-Android delivery in `NanobotKT QA`**
  - Ask the Agent to find a known QA workspace fixture and send it as an attachment.
  - Confirm file name, type, download, system open and share.
- [ ] **Step 4: Test failure states**
  - Oversized file, unsupported server MIME, interrupted upload, expired URL, missing local handler and offline Gateway.
- [ ] **Step 5: Run final checks**
  - Run `git diff --check`.
  - Run `sh scripts/check-release.sh Dev` from a clean worktree before push.
  - Run the complete target-device path again after the final build.

## Delivery sequence

1. Map the existing server protocol and lock compatibility tests.
2. Land the Android model and wire compatibility tests.
3. Land the generic byte-transfer layer on the existing upload interface.
4. Land timeline reconciliation and remove the image-only cleanup behavior.
5. Land type-specific preview, download, open and share actions.
6. Complete Agent-to-Android contract tests.
7. Perform tablet QA, then commit and push the client changes.
