package com.nanobot.android.feature.chat.ui

import com.nanobot.android.core.model.ToolProgressEvent
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

internal enum class TerminalIssue { NonzeroExit, RuntimeTimeout, IdleTimeout, Terminated, WaitTimeout }

internal data class TerminalObservation(
    val runningSessionId: String? = null,
    val terminal: Boolean = false,
    val exitCode: Int? = null,
    val issue: TerminalIssue? = null,
    val output: String? = null,
) {
    val failed: Boolean
        get() = issue == TerminalIssue.NonzeroExit || issue == TerminalIssue.RuntimeTimeout ||
            issue == TerminalIssue.IdleTimeout
}

private val WaitTimeout = Regex("""\nWait timed out after [\d.]+s; session remains active\.$""")
private val WaitNotObserved = Regex("""\nWait target not observed: [^\n]*$""")
private val Elapsed = Regex("""\nElapsed: \d+(?:\.\d+)?s$""")
private val Running = Regex(
    """(?:^|\n)Process (running|stopping)\. session_id: ([a-f0-9]{12})\n""" +
        """(?:Output silent for \d+(?:\.\d+)?s; no stdout/stderr bytes observed\. This does not establish a stall\.\n)?""" +
        """Runtime remaining: (?:unlimited|\d+(?:\.\d+)?s)$""",
)
private val ExitCode = Regex("""(?:^|\n)Exit code: (-?\d+)$""")
private val EndOfOutputNotice = Regex(
    """(?:^|\n)(?:Stdin closed\.|Output collection ended before EOF; output may be incomplete\.)$""",
)
private val TerminalReason = Regex(
    """(?:^|\n)(Error: Command timed out; session was terminated\. Reason: max_runtime\.|""" +
        """Error: Output silence limit reached; session was terminated\. Reason: idle_timeout\.|""" +
        """Session terminated\. Reason: (?:cancelled|owner_closed|shutdown)\.)$""",
)

/** 只解析 Gateway 的末尾元数据；stdout 中伪装成退出码或会话号的内容不能结束一条支线。 */
internal fun ToolProgressEvent.terminalObservation(): TerminalObservation {
    val name = activityName()
    if (name != "exec_session" && !name.isCommandTool()) return TerminalObservation()
    val payload = if (phase == "error") error ?: result else result
    val output = (payload as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull ?: return TerminalObservation()
    val tailSource = output.takeLast(16_384)
    val prefix = output.dropLast(tailSource.length)
    var tail = tailSource
        .removeSuffix("\n\n[Consider this result in the context of the user's goal and decide whether and how to proceed.]")
        .removeSuffix("\nInitial wait ended; session remains active.")
    val waitTimedOut = WaitTimeout.containsMatchIn(tail)
    tail = tail.replace(WaitTimeout, "").replace(WaitNotObserved, "")
    if (!Elapsed.containsMatchIn(tail)) return TerminalObservation()
    tail = tail.replace(Elapsed, "")
    Running.find(tail)?.let { match ->
        val expected = argumentText("session_id")
        val id = match.groupValues[2]
        if (expected == null || id == expected) {
            return TerminalObservation(
                runningSessionId = id.takeIf { match.groupValues[1] == "running" },
                issue = TerminalIssue.WaitTimeout.takeIf { waitTimedOut },
                output = (prefix + tail.substring(0, match.range.first)).trimEnd(),
            )
        }
    }
    val exit = ExitCode.find(tail) ?: return TerminalObservation()
    val code = exit.groupValues[1].toIntOrNull() ?: return TerminalObservation()
    if (waitTimedOut) return TerminalObservation(issue = TerminalIssue.WaitTimeout)
    var body = tail.substring(0, exit.range.first)
    repeat(2) { body = body.replace(EndOfOutputNotice, "") }
    val reason = TerminalReason.find(body)?.value
    val issue = when {
        reason?.endsWith("max_runtime.") == true && phase == "error" -> TerminalIssue.RuntimeTimeout
        reason?.endsWith("idle_timeout.") == true && phase == "error" -> TerminalIssue.IdleTimeout
        reason?.contains("Session terminated.") == true -> TerminalIssue.Terminated
        code != 0 -> TerminalIssue.NonzeroExit
        else -> null
    }
    return TerminalObservation(terminal = true, exitCode = code, issue = issue,
        output = (prefix + body.replace(TerminalReason, "")).trimEnd())
}
