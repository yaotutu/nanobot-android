package com.nanobot.android.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable enum class WorkspaceAccessMode { @SerialName("restricted") RESTRICTED, @SerialName("full") FULL }
@Serializable enum class DefaultAccessMode { @SerialName("default") DEFAULT, @SerialName("full") FULL }

@Serializable
data class WorkspaceSandboxStatus(
    @SerialName("restrict_to_workspace") val restrictToWorkspace: Boolean,
    @SerialName("workspace_root") val workspaceRoot: String,
    val level: String,
    val enforced: Boolean,
    val provider: String,
    @SerialName("provider_label") val providerLabel: String,
    val summary: String,
)

@Serializable
data class WorkspaceScope(
    @SerialName("project_path") val projectPath: String,
    @SerialName("project_name") val projectName: String? = null,
    @SerialName("access_mode") val accessMode: WorkspaceAccessMode,
    @SerialName("restrict_to_workspace") val restrictToWorkspace: Boolean? = null,
    @SerialName("sandbox_status") val sandboxStatus: WorkspaceSandboxStatus? = null,
)

@Serializable
data class WorkspacesPayload(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("default_access_mode") val defaultAccessMode: DefaultAccessMode,
    @SerialName("default_scope") val defaultScope: WorkspaceScope,
    val controls: WorkspaceControls,
    // 候选完全来自 Gateway，旧响应未提供时视为空。
    @SerialName("favorite_projects") val favoriteProjects: List<WorkspaceDirectory> = emptyList(),
    @SerialName("recent_projects") val recentProjects: List<WorkspaceDirectory> = emptyList(),
)

@Serializable
data class WorkspaceControls(
    @SerialName("can_change_project") val canChangeProject: Boolean,
    // 当前 Gateway 不一定声明完全访问能力，缺省时不授予新目录更高权限。
    @SerialName("can_use_full_access") val canUseFullAccess: Boolean = false,
    @SerialName("can_browse_directories") val canBrowseDirectories: Boolean = false,
    @SerialName("can_resolve_project") val canResolveProject: Boolean = false,
)

@Serializable
data class WorkspaceDirectory(val path: String, val name: String)

@Serializable
data class WorkspaceDirectories(
    val path: String,
    val parent: String? = null,
    val entries: List<WorkspaceDirectory>,
    val truncated: Boolean = false,
)
