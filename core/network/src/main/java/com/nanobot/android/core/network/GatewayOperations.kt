package com.nanobot.android.core.network

/** 最新 Gateway 的只读入口与 WebUI mutation 分别登记；业务层调用操作，不维护 URL 或帧格式。 */
enum class GatewayRead(internal val path: String) {
    SETTINGS("/api/settings"),
    PROVIDER_MODELS("/api/settings/provider-models"),
    VERSION_CHECK("/api/settings/version-check"),
    SESSIONS("/api/sessions"),
    SIDEBAR_STATE("/api/webui/sidebar-state"),
    WORKSPACE_DIRECTORIES("/api/workspaces/directories"),
    WORKSPACES("/api/workspaces"),
    CLI_APPS("/api/settings/cli-apps"),
    MCP_PRESETS("/api/settings/mcp-presets"),
    COMMANDS("/api/commands"),
    FEATURES("/api/settings/nanobot-features"),
    PAIRING("/api/settings/pairing"),
    AUTOMATIONS("/api/webui/automations"),
    SKILLS("/api/webui/skills"),
}

/** 超时属于线协议操作，安装及频道连接使用与 WebUI 一致的较长等待时间。 */
enum class GatewayMutation(internal val action: String, internal val timeoutMs: Long = 20_000) {
    AUTOMATION_CHANGE_CHAT("automation.change_chat"),
    AUTOMATION_DELETE("automation.delete"),
    AUTOMATION_DISABLE("automation.disable"),
    AUTOMATION_ENABLE("automation.enable"),
    AUTOMATION_RUN("automation.run"),
    AUTOMATION_UPDATE("automation.update"),
    RECOVERY_CONTINUE("recovery.continue"),
    RECOVERY_DISMISS("recovery.dismiss"),
    SESSION_DELETE("session.delete"),
    SESSIONS_ARCHIVE("sessions.archive"),
    SETTINGS_AGENT_UPDATE("settings.agent.update"),
    SETTINGS_CHANNEL_CONFIGURE("settings.channel.configure", 150_000),
    SETTINGS_CHANNEL_CONNECT_CANCEL("settings.channel.connect.cancel"),
    SETTINGS_CHANNEL_CONNECT_POLL("settings.channel.connect.poll", 150_000),
    SETTINGS_CHANNEL_CONNECT_START("settings.channel.connect.start", 150_000),
    SETTINGS_CHANNEL_VALIDATE("settings.channel.validate"),
    SETTINGS_CLI_APP_INSTALL("settings.cli_app.install", 150_000),
    SETTINGS_CLI_APP_TEST("settings.cli_app.test"),
    SETTINGS_CLI_APP_UNINSTALL("settings.cli_app.uninstall"),
    SETTINGS_CLI_APP_UPDATE("settings.cli_app.update", 150_000),
    SETTINGS_FEATURE_DISABLE("settings.feature.disable"),
    SETTINGS_FEATURE_ENABLE("settings.feature.enable", 150_000),
    SETTINGS_IMAGE_GENERATION_UPDATE("settings.image_generation.update"),
    SETTINGS_MCP_CUSTOM("settings.mcp.custom"),
    SETTINGS_MCP_DISABLE("settings.mcp.disable"),
    SETTINGS_MCP_ENABLE("settings.mcp.enable"),
    SETTINGS_MCP_IMPORT("settings.mcp.import"),
    SETTINGS_MCP_IMPORT_CURSOR("settings.mcp.import_cursor"),
    SETTINGS_MCP_OAUTH_CANCEL("settings.mcp.oauth_cancel"),
    SETTINGS_MCP_OAUTH_COMPLETE("settings.mcp.oauth_complete"),
    SETTINGS_MCP_OAUTH_START("settings.mcp.oauth_start"),
    SETTINGS_MCP_PROXY("settings.mcp.proxy"),
    SETTINGS_MCP_RECONNECT("settings.mcp.reconnect"),
    SETTINGS_MCP_REMOVE("settings.mcp.remove"),
    SETTINGS_MCP_TEST("settings.mcp.test"),
    SETTINGS_MCP_TOOLS("settings.mcp.tools"),
    SETTINGS_MODEL_CALL_ORDER_UPDATE("settings.model_call_order.update"),
    SETTINGS_MODEL_CONFIGURATION_CREATE("settings.model_configuration.create"),
    SETTINGS_MODEL_CONFIGURATION_DELETE("settings.model_configuration.delete"),
    SETTINGS_MODEL_CONFIGURATION_MIGRATE("settings.model_configuration.migrate"),
    SETTINGS_MODEL_CONFIGURATION_UPDATE("settings.model_configuration.update"),
    SETTINGS_NETWORK_SAFETY_UPDATE("settings.network_safety.update"),
    SETTINGS_PAIRING_APPROVE("settings.pairing.approve"),
    SETTINGS_PAIRING_DENY("settings.pairing.deny"),
    SETTINGS_PROVIDER_CREATE("settings.provider.create"),
    SETTINGS_PROVIDER_OAUTH_COMPLETE("settings.provider.oauth_complete"),
    SETTINGS_PROVIDER_OAUTH_LOGIN("settings.provider.oauth_login"),
    SETTINGS_PROVIDER_OAUTH_LOGOUT("settings.provider.oauth_logout"),
    SETTINGS_PROVIDER_TEST("settings.provider.test"),
    SETTINGS_PROVIDER_UPDATE("settings.provider.update"),
    SETTINGS_TRANSCRIPTION_UPDATE("settings.transcription.update"),
    SETTINGS_WEB_SEARCH_UPDATE("settings.web_search.update"),
    SIDEBAR_UPDATE("sidebar.update"),
    WORKSPACE_RESOLVE_PROJECT("workspace.resolve_project"),
    ;

    companion object {
        /** 业务只传操作名，线上命名空间保留在协议登记处。 */
        fun automation(action: String): GatewayMutation = named("automation.$action")

        fun cliApp(action: String): GatewayMutation = named("settings.cli_app.$action")

        fun mcp(action: String): GatewayMutation = named("settings.mcp.$action")

        fun pairing(action: String): GatewayMutation = named("settings.pairing.$action")

        private val byAction = entries.associateBy(GatewayMutation::action)

        /** UI 的枚举操作映射到显式登记的动作，拒绝未声明的动态动作。 */
        fun named(action: String): GatewayMutation = requireNotNull(byAction[action]) { "unsupported_gateway_action" }
    }
}
