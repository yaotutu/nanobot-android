package com.nanobot.android.feature.chat.composer

import com.nanobot.android.core.model.SlashCommand

internal enum class ResolvedSlashCommandLifecycle {
    SIDE_CHANNEL,
    FINALIZE_ACTIVE_TURN,
    STOP_ACTIVE_TURN,
    AGENT_TURN,
}

internal fun SlashCommand.hasSupportedLifecycle(): Boolean = lifecycle in setOf(
    "side_channel",
    "finalize_active_turn",
    "stop_active_turn",
    "agent_turn",
    "agent_turn_with_args",
)

internal fun matchingSlashCommand(
    content: String,
    commands: List<SlashCommand>,
): SlashCommand? {
    val trimmed = content.trimStart()
    val name = trimmed.substringBeforeWhitespace()
    if (!name.startsWith('/')) return null
    val match = commands.firstOrNull { it.command == name } ?: return null
    val args = trimmed.drop(name.length).trim()
    if (args.isNotEmpty() && !match.acceptsArgs) return null
    return match
}

internal fun slashCommandLifecycle(
    content: String,
    commands: List<SlashCommand>,
): ResolvedSlashCommandLifecycle? {
    val match = matchingSlashCommand(content, commands) ?: return null
    return when (match.lifecycle) {
        "side_channel" -> ResolvedSlashCommandLifecycle.SIDE_CHANNEL
        "finalize_active_turn" -> ResolvedSlashCommandLifecycle.FINALIZE_ACTIVE_TURN
        "stop_active_turn" -> ResolvedSlashCommandLifecycle.STOP_ACTIVE_TURN
        "agent_turn" -> ResolvedSlashCommandLifecycle.AGENT_TURN
        "agent_turn_with_args" -> {
            val args = content.trimStart().drop(match.command.length).trim()
            if (args.isEmpty()) ResolvedSlashCommandLifecycle.SIDE_CHANNEL
            else ResolvedSlashCommandLifecycle.AGENT_TURN
        }
        else -> null
    }
}

internal fun ResolvedSlashCommandLifecycle?.isSideChannel(): Boolean = when (this) {
    ResolvedSlashCommandLifecycle.SIDE_CHANNEL,
    ResolvedSlashCommandLifecycle.FINALIZE_ACTIVE_TURN,
    ResolvedSlashCommandLifecycle.STOP_ACTIVE_TURN,
    -> true
    else -> false
}

/** 面板只处理当前 Gateway 的可选命令，最近点选的在前，其余按命令名排序。 */
internal fun slashCommandChoices(
    commands: List<SlashCommand>,
    recentCommands: List<String>,
): List<SlashCommand> {
    // 复用已有的最近记录，历史中可能有 Skill 或当前 Gateway 已移除的命令，只用来给当前候选排名。
    val recentRanks = recentCommands.distinct().withIndex().associate { (index, name) -> name to index }
    return commands
        .filter { command ->
            // 重启不属于移动端入口，停止运行仍由聊天主操作处理。
            command.hasSupportedLifecycle() &&
                command.command != "/restart" &&
                command.command != "/stop" &&
                command.lifecycle != "stop_active_turn"
        }
        .distinctBy(SlashCommand::command)
        .sortedWith(
            compareBy<SlashCommand> { recentRanks[it.command] ?: Int.MAX_VALUE }
                .thenBy { it.command.lowercase() }
                .thenBy { it.command },
        )
}

private fun String.substringBeforeWhitespace(): String {
    val index = indexOfFirst(Char::isWhitespace)
    return if (index < 0) this else substring(0, index)
}
