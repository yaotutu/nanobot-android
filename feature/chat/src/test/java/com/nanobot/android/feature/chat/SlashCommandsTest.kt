package com.nanobot.android.feature.chat

import com.nanobot.android.feature.chat.composer.ResolvedSlashCommandLifecycle
import com.nanobot.android.feature.chat.composer.matchingSlashCommand
import com.nanobot.android.feature.chat.composer.slashCommandLifecycle
import com.nanobot.android.feature.chat.composer.slashCommandChoices
import com.nanobot.android.core.model.SlashCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SlashCommandsTest {
    @Test
    fun `matching command requires an exact command name`() {
        val commands = listOf(command("/status", "side_channel"))

        assertEquals(commands.single(), matchingSlashCommand("  /status  ", commands))
        assertNull(matchingSlashCommand("/status-more", commands))
    }

    @Test
    fun `matching command rejects arguments when unsupported`() {
        val commands = listOf(command("/status", "side_channel", acceptsArgs = false))

        assertNull(matchingSlashCommand("/status now", commands))
    }

    @Test
    fun `agent turn with args is side channel without args`() {
        val commands = listOf(command("/model", "agent_turn_with_args", acceptsArgs = true))

        assertEquals(
            ResolvedSlashCommandLifecycle.SIDE_CHANNEL,
            slashCommandLifecycle("/model", commands),
        )
    }

    @Test
    fun `agent turn with args starts agent turn when args are present`() {
        val commands = listOf(command("/model", "agent_turn_with_args", acceptsArgs = true))

        assertEquals(
            ResolvedSlashCommandLifecycle.AGENT_TURN,
            slashCommandLifecycle("/model fast", commands),
        )
    }

    @Test
    fun `picker lists the full supported catalog alphabetically without recents`() {
        val commands = buildList {
            add(command("/restart", "side_channel"))
            add(command("/stop", "stop_active_turn"))
            add(command("/halt", "stop_active_turn"))
            add(command("/unrecognized", "unknown"))
            repeat(10) { index -> add(command("/command${9 - index}", "side_channel")) }
        }

        // 列表自己负责滚动，目录无需再为内嵌建议限制 8 项，也不能绕过专用停止操作。
        assertEquals(
            (0..9).map { "/command$it" },
            slashCommandChoices(commands, emptyList()).map(SlashCommand::command),
        )
    }

    @Test
    fun `picker ranks available recent commands first without duplicates`() {
        val commands = listOf("/status", "/beta", "/model", "/Alpha", "/beta", "/restart", "/compact")
            .map { command(it, "side_channel") }
        // 旧 Gateway 的命令、Skill 和重复记录都不能变成额外的列表行。
        val recents = listOf("/removed", "/status", "\$review", "/model", "/status", "/restart")

        assertEquals(
            listOf("/status", "/model", "/Alpha", "/beta", "/compact"),
            slashCommandChoices(commands, recents).map(SlashCommand::command),
        )
    }

    private fun command(
        command: String,
        lifecycle: String,
        title: String = command,
        description: String = "$command description",
        argHint: String = "",
        acceptsArgs: Boolean = false,
    ) = SlashCommand(
        command = command,
        title = title,
        description = description,
        icon = "terminal",
        argHint = argHint,
        lifecycle = lifecycle,
        acceptsArgs = acceptsArgs,
    )
}
