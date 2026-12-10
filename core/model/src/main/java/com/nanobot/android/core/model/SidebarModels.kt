package com.nanobot.android.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ChatSummary(
    val key: String,
    val channel: String,
    @SerialName("chatId") val chatId: String,
    @SerialName("createdAt") val createdAt: String? = null,
    @SerialName("updatedAt") val updatedAt: String? = null,
    val title: String? = null,
    val preview: String = "",
    @SerialName("modelPreset") val modelPreset: String? = null,
    // Gateway 使用 Unix 秒时间戳并保留小数；客户端必须按浮点数接收，不能以 Long 解码运行中会话。
    @SerialName("runStartedAt") val runStartedAt: Double? = null,
    @SerialName("workspaceScope") val workspaceScope: WorkspaceScope? = null,
    // 归档由会话列表提供，侧栏偏好不参与读写。
    val archived: Boolean = false,
    // 规范会话活动时间，与标题及设置等元数据更新时间分开。旧快照可能没有此字段。
    @SerialName("conversationActivityMs") val conversationActivityMs: Long? = null,
)

@Serializable enum class SidebarDensity { @SerialName("comfortable") COMFORTABLE, @SerialName("compact") COMPACT }
@Serializable enum class SidebarSortMode { @SerialName("updated_desc") UPDATED_DESC, @SerialName("created_desc") CREATED_DESC, @SerialName("title_asc") TITLE_ASC }

@Serializable
data class SidebarView(
    val density: SidebarDensity = SidebarDensity.COMFORTABLE,
    @SerialName("show_previews") val showPreviews: Boolean = true,
    @SerialName("show_timestamps") val showTimestamps: Boolean = true,
    @SerialName("show_archived") val showArchived: Boolean = false,
    val sort: SidebarSortMode = SidebarSortMode.UPDATED_DESC,
)

@Serializable
data class SidebarStatePayload(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    @SerialName("pinned_keys") val pinnedKeys: List<String> = emptyList(),
    @SerialName("title_overrides") val titleOverrides: Map<String, String> = emptyMap(),
    @SerialName("project_name_overrides") val projectNameOverrides: Map<String, String> = emptyMap(),
    @SerialName("tags_by_key") val tagsByKey: Map<String, List<String>> = emptyMap(),
    @SerialName("collapsed_groups") val collapsedGroups: Map<String, Boolean> = emptyMap(),
    val view: SidebarView = SidebarView(),
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable data class SessionsPayload(val sessions: List<SessionRow> = emptyList())
@Serializable
data class SessionRow(
    val key: String,
    val channel: String = "webui",
    @SerialName("chat_id") val chatId: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    val title: String? = null,
    val preview: String? = null,
    @SerialName("model_preset") val modelPreset: String? = null,
    // 当前 `/api/sessions` 契约直接返回 Python `time.time()`，因此 wire 类型是带小数的 Unix 秒。
    @SerialName("run_started_at") val runStartedAt: Double? = null,
    @SerialName("workspace_scope") val workspaceScope: WorkspaceScope? = null,
    val archived: Boolean = false,
    // Gateway 提供毫秒级活动时间，可用于重连对账而不依赖会话摘要或展示时间。
    @SerialName("conversation_activity_ms") val conversationActivityMs: Long? = null,
)

@Serializable data class SessionDeleteResult(val deleted: Boolean = false, @SerialName("blocked_by_automations") val blockedByAutomations: Boolean = false)
