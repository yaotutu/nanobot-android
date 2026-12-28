package com.nanobot.android.core.network

/** 最新 Gateway 的只读入口与 WebUI mutation 分别登记；业务层调用操作，不维护 URL 或帧格式。 */
enum class GatewayRead(internal val path: String) {
    SETTINGS("/api/settings"),
    VERSION_CHECK("/api/settings/version-check"),
    SESSIONS("/api/sessions"),
    SIDEBAR_STATE("/api/webui/sidebar-state"),
    WORKSPACE_DIRECTORIES("/api/workspaces/directories"),
    WORKSPACES("/api/workspaces"),
    CLI_APPS("/api/settings/cli-apps"),
    MCP_PRESETS("/api/settings/mcp-presets"),
    COMMANDS("/api/commands"),
    SKILLS("/api/webui/skills"),
}

/** 仅登记 Android 仍会发出的 WebUI 写入，超时由传输层按该操作的配置处理。 */
enum class GatewayMutation(internal val action: String, internal val timeoutMs: Long = 20_000) {
    RECOVERY_CONTINUE("recovery.continue"),
    RECOVERY_DISMISS("recovery.dismiss"),
    SESSION_DELETE("session.delete"),
    SESSIONS_ARCHIVE("sessions.archive"),
    SIDEBAR_UPDATE("sidebar.update"),
    WORKSPACE_RESOLVE_PROJECT("workspace.resolve_project"),
}
