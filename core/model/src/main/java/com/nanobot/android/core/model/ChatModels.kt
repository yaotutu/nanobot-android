@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.nanobot.android.core.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonClassDiscriminator
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class OutboundMedia(
    @SerialName("data_url") val dataUrl: String,
    val name: String? = null,
    val mime: String? = null,
    val size: Long? = null,
)

/** 聊天帧仅携带当前连接已上传的附件引用。 */
@Serializable
data class UploadedMedia(val reference: String, val name: String? = null)

/** Gateway 回执和历史事件使用的通用附件描述。kind 只负责选择展示适配，不决定传输能力。 */
@Serializable
data class AttachmentDescriptor(
    val kind: String = "file",
    val url: String? = null,
    val name: String? = null,
    val mime: String? = null,
    val size: Long? = null,
    val document: String? = null,
)

@Serializable
data class UiMediaAttachment(
    val kind: String = "file",
    val url: String? = null,
    val name: String? = null,
    val mime: String? = null,
    val size: Long? = null,
    val document: String? = null,
    // 本地待确认消息的临时画面。回执可能早于首帧，保留数据供缩略图和新打开的大图回退，不写入历史。
    @kotlinx.serialization.Transient val localPreviewUrl: String? = null,
)

@Serializable data class UiImage(val url: String? = null, val name: String? = null)

@Serializable
data class UiCliAppAttachment(
    val name: String,
    @SerialName("display_name") val displayName: String? = null,
    val category: String? = null,
    @SerialName("entry_point") val entryPoint: String? = null,
    @SerialName("logo_url") val logoUrl: String? = null,
    @SerialName("brand_color") val brandColor: String? = null,
)

@Serializable
data class UiMcpPresetAttachment(
    val name: String,
    @SerialName("display_name") val displayName: String? = null,
    val category: String? = null,
    val transport: String? = null,
    val status: String? = null,
    val configured: Boolean? = null,
    @SerialName("logo_url") val logoUrl: String? = null,
    @SerialName("brand_color") val brandColor: String? = null,
)

/** 轨迹只消费子代理的状态、用时与版本；结果正文继续由工具回执承载。 */
@Serializable
data class SubagentActivityStatus(
    @SerialName("task_id") val taskId: String,
    val state: String,
    val revision: Long = 0,
    @SerialName("elapsed_seconds") val elapsedSeconds: Double? = null,
)

@Serializable
data class SubagentActivityPayload(val tasks: List<SubagentActivityStatus> = emptyList())

@Serializable data class UiMessageSource(val kind: String, val label: String? = null)

@Serializable
data class ToolProgressEvent(
    val version: Int? = null,
    val phase: String? = null,
    @SerialName("call_id") val callId: String? = null,
    val name: String? = null,
    val arguments: JsonElement? = null,
    val result: JsonElement? = null,
    val error: JsonElement? = null,
    val files: List<JsonElement>? = null,
    val embeds: List<JsonElement>? = null,
    val function: JsonElement? = null,
    // Gateway 仅为并行批次下发标识，旧记录可以缺省。
    @SerialName("batch_id") val batchId: String? = null,
)

@Serializable
data class UiFileDiff(
    val format: String,
    val context: Int? = null,
    val truncated: Boolean? = null,
    val text: String? = null,
)

/** Gateway 提供的整轮净修改，不能从逐次 Diff 的行数推导。 */
@Serializable
data class UiTurnFileDiff(
    val added: Int = 0,
    val deleted: Int = 0,
    val diff: UiFileDiff? = null,
)

@Serializable
data class UiFileEdit(
    val version: Int? = null,
    @SerialName("call_id") val callId: String,
    val tool: String,
    val path: String,
    @SerialName("absolute_path") val absolutePath: String? = null,
    val phase: String? = null,
    val added: Int = 0,
    val deleted: Int = 0,
    val approximate: Boolean? = null,
    val status: String,
    val operation: String? = null,
    val binary: Boolean? = null,
    val error: String? = null,
    val pending: Boolean? = null,
    val diff: UiFileDiff? = null,
    @SerialName("turn_diff") val turnDiff: UiTurnFileDiff? = null,
)

@Serializable data class AgentUiBlob(val kind: String, val data: JsonElement? = null)

/**
 * 服务端文件预览接口返回的内容。
 *
 * `content` 可能因为服务端大小限制而被截断，调用方必须同时检查 `truncated`，不能把截断内容误认为完整文件。
 */
@Serializable
data class FilePreviewPayload(
    val path: String,
    @SerialName("display_path") val displayPath: String,
    @SerialName("project_path") val projectPath: String,
    val language: String,
    val content: String,
    val size: Long,
    val truncated: Boolean,
)

@Serializable
data class UiMessage(
    val id: String,
    val role: String,
    val content: String,
    val kind: String? = null,
    val isStreaming: Boolean? = null,
    val createdAt: Long,
    val traces: List<String>? = null,
    val toolEvents: List<ToolProgressEvent>? = null,
    val fileEdits: List<UiFileEdit>? = null,
    val activitySegmentId: String? = null,
    val reasoning: String? = null,
    val reasoningStreaming: Boolean? = null,
    val latencyMs: Long? = null,
    val completedAt: Long? = null,
    val source: UiMessageSource? = null,
    val cliApps: List<UiCliAppAttachment>? = null,
    val mcpPresets: List<UiMcpPresetAttachment>? = null,
    val turnId: String? = null,
    val turnPhase: String? = null,
    val turnSeq: Int? = null,
    val media: List<UiMediaAttachment>? = null,
    val images: List<UiImage>? = null,
)

@Serializable
data class ThreadPage(
    @SerialName("before_cursor") val beforeCursor: String? = null,
    @SerialName("has_more_before") val hasMoreBefore: Boolean? = null,
    @SerialName("loaded_message_count") val loadedMessageCount: Int? = null,
    @SerialName("total_known_message_count") val totalKnownMessageCount: Int? = null,
    @SerialName("user_message_offset") val userMessageOffset: Int? = null,
)

@Serializable
data class WebUiThreadPayload(
    val schemaVersion: Int,
    val sessionKey: String? = null,
    val savedAt: String? = null,
    val messages: List<UiMessage> = emptyList(),
    // 新版 Gateway 返回规范事件，而不是已投影的 UI 消息；保留原始字段以兼容新增事件。
    val projection: String? = null,
    val events: List<kotlinx.serialization.json.JsonObject> = emptyList(),
    @SerialName("fork_boundary_message_count") val forkBoundaryMessageCount: Int? = null,
    @SerialName("completed_turn_ids") val completedTurnIds: List<String>? = null,
    @SerialName("has_pending_tool_calls") val hasPendingToolCalls: Boolean? = null,
    @SerialName("active_turn_id") val activeTurnId: String? = null,
    val page: ThreadPage? = null,
    @SerialName("workspace_scope") val workspaceScope: WorkspaceScope? = null,
)

/** Gateway 在实时事件、attach 回执和恢复操作结果中共用这份会话恢复状态。 */
@Serializable
data class ChatRecoveryState(
    @SerialName("recovery_id") val id: String,
    val status: String,
    val reason: String? = null,
    @SerialName("can_continue") val canContinue: Boolean? = null,
    @SerialName("failure_error_kind") val errorKind: String? = null,
    @SerialName("reply_preserved") val replyPreserved: Boolean = false,
) {
    val needsDecision: Boolean get() = status == "awaiting_user" || status == "failed"
}

/** 系统命令的结构化结果。只有明确的 switched_preset 才代表模型切换成功。 */
@Serializable
data class SystemCommandResult(
    val command: String? = null,
    @SerialName("switched_preset") val switchedPreset: String? = null,
)

@Serializable
@JsonClassDiscriminator("event")
sealed interface InboundEvent {
    /** Gateway 在归档等会话列表变更后广播，其他客户端据此重读规范快照。 */
    @Serializable
    @SerialName("sessions_changed")
    data object SessionsChanged : InboundEvent

    /** 其他设备改名或置顶后通知 Android 重新读取偏好；广播中的 state 不包含会话目录。 */
    @Serializable
    @SerialName("sidebar_state_updated")
    data object SidebarStateUpdated : InboundEvent

    /** Gateway 广播的是完整会话状态；列表中没有的会话也要清除之前的服务端未读。 */
    @Serializable
    @SerialName("active_dialogues")
    data class ActiveDialogues(val rows: List<ActiveDialogueRow>) : InboundEvent

    @Serializable
    data class ActiveDialogueRow(val key: String, val unread: Boolean = false)

    /** 认证 WebUI 操作的点对点响应，Transport 按请求编号消费。 */
    @Serializable
    @SerialName("webui_response")
    data class WebUiResponse(
        @SerialName("request_id") val requestId: String,
        val ok: Boolean,
        val result: JsonElement? = null,
        val error: WebUiResponseError? = null,
    ) : InboundEvent

    @Serializable
    data class WebUiResponseError(val status: Int, val message: String)

    @Serializable
    @SerialName("ready")
    data class Ready(
        @SerialName("chat_id") val chatId: String,
        @SerialName("client_id") val clientId: String,
        // 上传授权与当前 Socket 一起失效，仅交给 Transport 消费。
        val upload: AttachmentUploadGrant? = null,
    ) : InboundEvent

    @Serializable
    class AttachmentUploadGrant(val path: String, val token: String)

    @Serializable
    @SerialName("attached")
    data class Attached(
        @SerialName("chat_id") val chatId: String,
        // Gateway 挂接时给出当前仍活跃的回合，用于纠正断线期间已结束的本地订阅。
        @SerialName("live_turn_ids") val liveTurnIds: List<String>? = null,
        @SerialName("recovery_state") val recovery: ChatRecoveryState? = null,
        // 只有新建和分支回执携带请求编号，普通会话挂接仍使用同一事件名。
        @SerialName("request_id") val requestId: String? = null,
        // 由传输层在验明 Socket 后标记，避免旧连接的回执释放新连接上的队列。
        @kotlinx.serialization.Transient val connectionGeneration: Long? = null,
    ) : InboundEvent

    @Serializable
    @SerialName("message_accepted")
    data class MessageAccepted(
        @SerialName("chat_id") val chatId: String,
        @SerialName("turn_id") val turnId: String,
        // 新协议 ACK 区分启动回合与旁路命令；旧协议可能省略。
        @SerialName("starts_turn") val startsTurn: Boolean? = null,
        // 新版回执按发送顺序携带附件的签名地址；旧版可能不返回附件或只提供名称与地址。
        @SerialName("media_urls") val mediaUrls: List<AttachmentDescriptor>? = null,
        // turn_id 标识本次输入，active_turn_id 可以是同会话中更早启动的另一个回合。
        @SerialName("active_turn_id") val activeTurnId: String? = null,
        @SerialName("waiting_for_model") val waitingForModel: Boolean = false,
    ) : InboundEvent

    /** 其他 WebUI 客户端发送消息时，Gateway 用该事件广播输入和当前运行归属。 */
    @Serializable
    @SerialName("user_message")
    data class UserMessage(
        @SerialName("chat_id") val chatId: String,
        @SerialName("turn_id") val turnId: String? = null,
        @SerialName("active_turn_id") val activeTurnId: String? = null,
        @SerialName("starts_turn") val startsTurn: Boolean? = null,
        @SerialName("waiting_for_model") val waitingForModel: Boolean = false,
    ) : InboundEvent

    @Serializable
    @SerialName("message")
    data class Message(
        @SerialName("chat_id") val chatId: String,
        val text: String,
        val kind: String? = null,
        val media: List<String>? = null,
        @SerialName("media_urls") val mediaUrls: List<AttachmentDescriptor>? = null,
        @SerialName("tool_events") val toolEvents: List<ToolProgressEvent>? = null,
        @SerialName("latency_ms") val latencyMs: Long? = null,
        @SerialName("turn_id") val turnId: String? = null,
        @SerialName("turn_phase") val turnPhase: String? = null,
        @SerialName("turn_seq") val turnSeq: Int? = null,
        @SerialName("reply_to") val replyTo: String? = null,
        val source: UiMessageSource? = null,
        @SerialName("agent_ui") val agentUi: AgentUiBlob? = null,
        @SerialName("command_result") val commandResult: SystemCommandResult? = null,
    ) : InboundEvent

    @Serializable
    @SerialName("file_edit")
    data class FileEdit(
        @SerialName("chat_id") val chatId: String,
        val edits: List<UiFileEdit>,
        @SerialName("turn_id") val turnId: String? = null,
        @SerialName("turn_phase") val turnPhase: String? = null,
        @SerialName("turn_seq") val turnSeq: Int? = null,
    ) : InboundEvent

    @Serializable
    @SerialName("delta")
    data class Delta(
        @SerialName("chat_id") val chatId: String,
        val text: String,
        @SerialName("stream_id") val streamId: String? = null,
        @SerialName("turn_id") val turnId: String? = null,
        @SerialName("turn_phase") val turnPhase: String? = null,
        @SerialName("turn_seq") val turnSeq: Int? = null,
    ) : InboundEvent

    @Serializable
    @SerialName("reasoning_delta")
    data class ReasoningDelta(
        @SerialName("chat_id") val chatId: String,
        val text: String,
        @SerialName("stream_id") val streamId: String? = null,
        @SerialName("turn_id") val turnId: String? = null,
        @SerialName("turn_phase") val turnPhase: String? = null,
        @SerialName("turn_seq") val turnSeq: Int? = null,
    ) : InboundEvent

    @Serializable
    @SerialName("reasoning_end")
    data class ReasoningEnd(
        @SerialName("chat_id") val chatId: String,
        @SerialName("stream_id") val streamId: String? = null,
        @SerialName("turn_id") val turnId: String? = null,
        @SerialName("turn_phase") val turnPhase: String? = null,
        @SerialName("turn_seq") val turnSeq: Int? = null,
    ) : InboundEvent

    @Serializable
    @SerialName("stream_end")
    data class StreamEnd(
        @SerialName("chat_id") val chatId: String,
        @SerialName("stream_id") val streamId: String? = null,
        val text: String? = null,
        val resuming: Boolean? = null,
        @SerialName("merge_next") val mergeNext: Boolean? = null,
        @SerialName("turn_id") val turnId: String? = null,
        @SerialName("turn_phase") val turnPhase: String? = null,
        @SerialName("turn_seq") val turnSeq: Int? = null,
    ) : InboundEvent

    @Serializable
    @SerialName("subagent_task")
    data class SubagentTask(
        @SerialName("chat_id") val chatId: String,
        val task: SubagentActivityStatus,
    ) : InboundEvent

    @Serializable
    @SerialName("turn_end")
    data class TurnEnd(
        @SerialName("chat_id") val chatId: String,
        @SerialName("latency_ms") val latencyMs: Long? = null,
        @SerialName("turn_id") val turnId: String? = null,
        @SerialName("turn_phase") val turnPhase: String? = null,
        @SerialName("turn_seq") val turnSeq: Int? = null,
        @SerialName("goal_state") val goalState: GoalStatePayload? = null,
        // 正常完成可以省略 outcome；只有明确的 failed 才发布失败提示。
        val outcome: String? = null,
        @SerialName("failure_kind") val failureKind: String? = null,
        @SerialName("failure_error_kind") val failureErrorKind: String? = null,
        @SerialName("failure_attempts") val failureAttempts: Int? = null,
    ) : InboundEvent

    /** 重试由 Gateway 执行，客户端只展示收到的状态和时间。 */
    @Serializable
    @SerialName("retry_status")
    data class RetryStatus(
        @SerialName("chat_id") val chatId: String,
        val state: String,
        val attempt: Int? = null,
        @SerialName("max_attempts") val maxAttempts: Int? = null,
        @SerialName("error_kind") val errorKind: String? = null,
        @SerialName("retry_after_s") val retryAfterSeconds: Double? = null,
        @SerialName("turn_id") val turnId: String? = null,
    ) : InboundEvent

    /** 恢复广播使用扁平结构，转换成与 attach 相同的状态后再交给会话消费。 */
    @Serializable
    @SerialName("recovery_state")
    data class Recovery(
        @SerialName("chat_id") val chatId: String,
        @SerialName("recovery_id") val id: String,
        val status: String,
        val reason: String? = null,
        @SerialName("can_continue") val canContinue: Boolean? = null,
        @SerialName("failure_error_kind") val errorKind: String? = null,
        @SerialName("reply_preserved") val replyPreserved: Boolean = false,
    ) : InboundEvent {
        fun toState() = ChatRecoveryState(id, status, reason, canContinue, errorKind, replyPreserved)
    }

    /** 即时通知可能没有 turn id，只用于反馈错误，不能据此结束活动回合。 */
    @Serializable
    @SerialName("turn_failure_notice")
    data class TurnFailureNotice(
        @SerialName("chat_id") val chatId: String,
        @SerialName("failure_kind") val failureKind: String,
        @SerialName("failure_error_kind") val errorKind: String? = null,
    ) : InboundEvent

    @Serializable
    @SerialName("goal_status")
    data class GoalStatus(
        @SerialName("chat_id") val chatId: String,
        val status: String,
        // Gateway 的运行开始时间保留秒的小数部分；整型解码会丢弃整条 running 事件。
        @SerialName("started_at") val startedAt: Double? = null,
        @SerialName("turn_id") val turnId: String? = null,
    ) : InboundEvent

    @Serializable
    @SerialName("session_updated")
    data class SessionUpdated(
        @SerialName("chat_id") val chatId: String,
        val scope: String? = null,
        @SerialName("workspace_scope") val workspaceScope: WorkspaceScope? = null,
    ) : InboundEvent

    @Serializable
    @SerialName("transcription_result")
    data class TranscriptionResult(
        @SerialName("request_id") val requestId: String,
        val text: String,
    ) : InboundEvent

    @Serializable
    @SerialName("transcription_error")
    data class TranscriptionError(
        @SerialName("request_id") val requestId: String? = null,
        val detail: String? = null,
        val provider: String? = null,
    ) : InboundEvent

    @Serializable
    @SerialName("runtime_model_updated")
    data class RuntimeModelUpdated(
        @SerialName("model_name") val modelName: String,
        @SerialName("model_preset") val modelPreset: String? = null,
    ) : InboundEvent

    @Serializable
    @SerialName("turn_model_updated")
    data class TurnModelUpdated(
        @SerialName("chat_id") val chatId: String,
        @SerialName("model_name") val modelName: String,
    ) : InboundEvent

    @Serializable
    @SerialName("goal_state")
    data class GoalState(
        @SerialName("chat_id") val chatId: String,
        @SerialName("goal_state") val goalState: GoalStatePayload,
    ) : InboundEvent

    @Serializable
    @SerialName("error")
    data class Error(
        @SerialName("chat_id") val chatId: String? = null,
        val detail: String? = null,
        val reason: String? = null,
        @SerialName("turn_id") val turnId: String? = null,
        // 创建失败可能没有 chat_id，必须使用原创建请求的编号关联。
        @SerialName("request_id") val requestId: String? = null,
    ) : InboundEvent
}

@Serializable
@JsonClassDiscriminator("type")
sealed interface OutboundFrame {
    /** 使用 Bootstrap 建立的 WebUI Socket，单次变更必须携带唯一请求编号。 */
    @Serializable
    @SerialName("webui_request")
    data class WebUiRequest(
        @SerialName("request_id") val requestId: String,
        val action: String,
        val payload: JsonObject,
    ) : OutboundFrame

    @Serializable
    @SerialName("new_chat")
    data class NewChat(
        @SerialName("workspace_scope") val workspaceScope: WorkspaceScope? = null,
        @SerialName("request_id") val requestId: String,
    ) : OutboundFrame

    @Serializable
    @SerialName("fork_chat")
    data class ForkChat(
        @SerialName("source_chat_id") val sourceChatId: String,
        @SerialName("before_user_index") val beforeUserIndex: Int,
        val title: String? = null,
        @SerialName("request_id") val requestId: String,
    ) : OutboundFrame

    @Serializable
    @SerialName("attach")
    data class Attach(@SerialName("chat_id") val chatId: String) : OutboundFrame

    /** 订阅 Gateway 的会话状态；重连时重新订阅以接收其他设备的已读变更。 */
    @Serializable
    @SerialName("get_active_dialogues")
    data object GetActiveDialogues : OutboundFrame

    /** 只上报真实的会话阅读或新回复，不覆盖 Gateway 保存的置顶、队列等其他状态。 */
    @Serializable
    @SerialName("update_active_dialogue")
    data class UpdateDialogueUnread(val key: String, val unread: Boolean) : OutboundFrame

    @Serializable
    @SerialName("set_workspace_scope")
    data class SetWorkspaceScope(
        @SerialName("chat_id") val chatId: String,
        @SerialName("workspace_scope") val workspaceScope: WorkspaceScope,
    ) : OutboundFrame

    @Serializable
    @SerialName("message")
    data class Message(
        @SerialName("chat_id") val chatId: String,
        val content: String,
        val media: List<UploadedMedia>? = null,
        @SerialName("cli_apps") val cliApps: List<UiCliAppAttachment>? = null,
        @SerialName("mcp_presets") val mcpPresets: List<UiMcpPresetAttachment>? = null,
        @SerialName("quoted_context") val quotedContext: String? = null,
        @SerialName("workspace_scope") val workspaceScope: WorkspaceScope? = null,
        @SerialName("turn_id") val turnId: String,
        val webui: Boolean,
    ) : OutboundFrame

    @Serializable
    @SerialName("transcribe_audio")
    data class TranscribeAudio(
        @SerialName("request_id") val requestId: String,
        @SerialName("data_url") val dataUrl: String,
        @SerialName("duration_ms") val durationMs: Long? = null,
    ) : OutboundFrame
}
