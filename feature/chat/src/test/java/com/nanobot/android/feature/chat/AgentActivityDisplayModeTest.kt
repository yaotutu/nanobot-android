package com.nanobot.android.feature.chat

import com.nanobot.android.feature.chat.ui.ActivityDisplayMode
import com.nanobot.android.feature.chat.ui.TrajectoryEntry
import com.nanobot.android.feature.chat.ui.TrajectoryOutcome
import com.nanobot.android.feature.chat.ui.TerminalIssue
import com.nanobot.android.feature.chat.ui.terminalObservation
import com.nanobot.android.feature.chat.ui.foldPassiveExecChecks
import com.nanobot.android.core.model.UiTurnFileDiff
import com.nanobot.android.core.model.UiFileDiff
import com.nanobot.android.core.model.SubagentActivityStatus
import kotlinx.serialization.json.JsonPrimitive
import com.nanobot.android.feature.chat.ui.buildActivityPresentation
import com.nanobot.android.feature.chat.ui.currentActivityForRecord
import com.nanobot.android.feature.chat.ui.orderedTrajectory
import com.nanobot.android.feature.chat.ui.foldAdjacentExec
import com.nanobot.android.feature.chat.ui.capabilityInitials
import com.nanobot.android.feature.chat.ui.computeTrajectoryMotionSchedule
import com.nanobot.android.feature.chat.ui.incrementalGrowthDurationMs
import com.nanobot.android.feature.chat.ui.initialRowSweepDelayMs
import com.nanobot.android.feature.chat.ui.initialSweepDurationMs
import com.nanobot.android.feature.chat.ui.parseBrandColorHex
import com.nanobot.android.feature.chat.ui.trajectoryGeometry
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.nanobot.android.feature.chat.ui.ChatScreen
import com.nanobot.android.feature.chat.ui.activityDisplayMode
import com.nanobot.android.feature.chat.ui.activityStepCount
import com.nanobot.android.feature.chat.ui.visibleChatTimelineItems
import com.nanobot.android.feature.chat.timeline.ChatTimelineItem
import com.nanobot.android.core.model.ToolProgressEvent
import com.nanobot.android.core.model.UiFileEdit
import com.nanobot.android.core.model.UiImage
import com.nanobot.android.core.model.UiMediaAttachment
import com.nanobot.android.core.model.UiMessage
import com.nanobot.android.core.model.UiMessageSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 锁定 Activity 在主时间轴中的视觉等级，避免后续新增 trace 类型时把内部推理重新暴露成大卡片。
 *
 * 这些测试只验证纯展示策略，不依赖 Compose 运行时：Gateway 原始消息先被装入不可变时间轴模型，
 * 再由 [activityDisplayMode] 根据执行状态和可复查价值决定隐藏、紧凑或强调展示。
 */
class AgentActivityDisplayModeTest {
    @Test
    fun `完成的纯 reasoning 默认隐藏`() {
        val item = activity(message(reasoning = "内部分析过程"))

        assertEquals(ActivityDisplayMode.Hidden, activityDisplayMode(item))
    }

    @Test
    fun `完成的真实工具保留紧凑摘要`() {
        val item =
            activity(
                message(
                    toolEvents =
                        listOf(
                            ToolProgressEvent(
                                phase = "completed",
                                callId = "read-1",
                                name = "read_file",
                            )
                        )
                )
            )

        assertEquals(ActivityDisplayMode.Compact, activityDisplayMode(item))
    }

    @Test
    fun `完成的文件修改保留紧凑摘要`() {
        val item =
            activity(
                message(
                    fileEdits =
                        listOf(
                            UiFileEdit(
                                callId = "patch-1",
                                tool = "apply_patch",
                                path = "feature/chat/ChatScreen.kt",
                                status = "completed",
                            )
                        )
                )
            )

        assertEquals(ActivityDisplayMode.Compact, activityDisplayMode(item))
    }

    @Test
    fun `完成的普通 trace 文本默认隐藏`() {
        val item = activity(message(content = "内部过程", kind = "trace"))

        assertEquals(ActivityDisplayMode.Hidden, activityDisplayMode(item))
    }

    @Test
    fun `完成的旧 tool 角色保留紧凑摘要`() {
        val item = activity(message(role = "tool", content = "web_fetch(...)", kind = null))

        assertEquals(ActivityDisplayMode.Compact, activityDisplayMode(item))
    }

    @Test
    fun `旧 tool 角色按真实消息数量计算步骤`() {
        val item =
            activity(
                message(role = "tool", content = "same", kind = null),
                message(role = "tool", content = "same", kind = null),
                message(role = "tool", content = "", kind = null),
            )

        // 相同或空结果仍代表独立工具调用，摘要必须显示 3 个步骤，不能被 distinct/filter 吞掉。
        assertEquals(3, activityStepCount(item))
    }

    @Test
    fun `结构化 role tool 不会与 content 重复计数`() {
        val item =
            activity(
                message(
                    role = "tool",
                    content = "web_search(...)",
                    toolEvents =
                        listOf(
                            ToolProgressEvent(
                                phase = "completed",
                                callId = "search-1",
                                name = "web_search",
                            )
                        ),
                )
            )

        assertEquals(1, activityStepCount(item))
    }

    @Test
    fun `流式空占位使用强调展示`() {
        val item = activity(message(), isStreaming = true)

        assertEquals(ActivityDisplayMode.Emphasized, activityDisplayMode(item))
    }

    @Test
    fun `工具失败使用强调展示`() {
        val item =
            activity(
                message(
                    toolEvents =
                        listOf(
                            ToolProgressEvent(
                                phase = "failed",
                                callId = "tool-1",
                                name = "shell",
                            )
                        )
                )
            )

        assertEquals(ActivityDisplayMode.Emphasized, activityDisplayMode(item))
    }

    @Test
    fun `等待用户确认使用强调展示`() {
        val item =
            activity(
                message(
                    toolEvents =
                        listOf(
                            ToolProgressEvent(
                                phase = "awaiting_confirmation",
                                callId = "confirm-1",
                                name = "dangerous_action",
                            )
                        )
                )
            )

        assertEquals(ActivityDisplayMode.Emphasized, activityDisplayMode(item))
    }

    @Test
    fun `可见时间轴移除隐藏 Activity 并保持其他单元顺序`() {
        val user =
            ChatTimelineItem.UserMessage(
                message = message(role = "user", content = "hello", kind = null),
                originalIndex = 0,
            )
        val hidden = activity(message(reasoning = "内部分析过程"))
        val durable =
            activity(
                message(
                    toolEvents =
                        listOf(
                            ToolProgressEvent(
                                phase = "completed",
                                callId = "read-2",
                                name = "read_file",
                            )
                        )
                )
            )

        val visible = visibleChatTimelineItems(listOf(user, hidden, durable))

        // 隐藏项必须在生成 LazyColumn 索引前移除；保留下来的顺序决定导航和尾部滚动目标。
        assertEquals(listOf(user, durable), visible)
    }

    @Test
    fun `可见时间轴过滤无渲染内容的空助手消息并保留有效回复`() {
        val emptyAssistant =
            ChatTimelineItem.AssistantMessage(
                message = message(role = "assistant", content = "", kind = null),
                originalIndex = 0,
            )
        val textAssistant =
            ChatTimelineItem.AssistantMessage(
                message = message(role = "assistant", content = "正文回复", kind = null),
                originalIndex = 1,
            )
        val mediaAssistant =
            ChatTimelineItem.AssistantMessage(
                message =
                    message(role = "assistant", content = "", kind = null).copy(
                        images = listOf(UiImage(url = "https://example.invalid/a.png"))
                    ),
                originalIndex = 2,
            )
        val streamingAssistant =
            ChatTimelineItem.AssistantMessage(
                message = message(role = "assistant", content = "", kind = null).copy(isStreaming = true),
                originalIndex = 3,
            )
        val automationAssistant =
            ChatTimelineItem.AssistantMessage(
                message =
                    message(role = "assistant", content = "", kind = null).copy(
                        source = UiMessageSource(kind = "automation", label = "Daily")
                    ),
                originalIndex = 4,
            )
        val legacyMediaAssistant =
            ChatTimelineItem.AssistantMessage(
                message =
                    message(role = "assistant", content = "", kind = null).copy(
                        media = listOf(UiMediaAttachment(kind = "file", url = "/a.txt", name = "a.txt"))
                    ),
                originalIndex = 5,
            )

        val visible =
            visibleChatTimelineItems(
                listOf(
                    emptyAssistant,
                    textAssistant,
                    mediaAssistant,
                    streamingAssistant,
                    automationAssistant,
                    legacyMediaAssistant,
                )
            )

        assertEquals(
            listOf(
                textAssistant,
                mediaAssistant,
                streamingAssistant,
                automationAssistant,
                legacyMediaAssistant,
            ),
            visible,
        )
    }

    @Test
    fun `子代理在创建时分叉且后续思考和工具保留原顺序`() {
        val create = ToolProgressEvent(
            callId = "create-a",
            name = "subagent",
            phase = "start",
            arguments = buildJsonObject {
                put("action", "create")
                put("label", "Read only QA")
            },
        )
        val createB = create.copy(callId = "create-b")
        val messages = listOf(
            message(reasoning = "Plan"),
            message(toolEvents = listOf(create, createB)),
            message(reasoning = "Continue"),
            message(toolEvents = listOf(create.copy(phase = "end", arguments = null))),
            message(toolEvents = listOf(ToolProgressEvent(callId = "read", name = "read_file"))),
        )
        val rows = orderedTrajectory(messages, buildActivityPresentation(messages))
        val rails = trajectoryGeometry(rows)

        // 回执更新首个节点；等待任务时主线上的推理和读取不会被挪到工具列表之外。
        assertEquals("end", (rows[1] as TrajectoryEntry.Tool).event.phase)
        assertEquals(TrajectoryEntry.Reasoning("Continue"), rows[3])
        assertEquals(listOf(-1, 0, 1, -1, -1), rails.map { it.nodeLane })
        assertEquals(1, rails[1].rails.single().firstRow)
        assertEquals(2, rails.last().rails.size)
        assertFalse(rails.last().rails.any { it.merges })
        // 支线入场只推进当前行区间，前一段画完后才进入下一行。
        val branch = rails[1].rails.single()
        assertEquals(1f, branch.rowProgress(0.25f, 1))
        assertEquals(0f, branch.rowProgress(0.25f, 2))
        assertEquals(0.5f, branch.rowProgress(0.375f, 2))
    }

    @Test
    fun `同一次文件修改只占一个轨迹节点`() {
        val patch = ToolProgressEvent(callId = "patch", name = "apply_patch")
        val read = ToolProgressEvent(callId = "read", name = "read_file")
        val edit = UiFileEdit(callId = "patch", tool = "apply_patch", path = "src/sample.kt", status = "success")
        val messages = listOf(
            message(toolEvents = listOf(patch)),
            message(fileEdits = listOf(edit)),
            message(toolEvents = listOf(read)),
        )
        val rows = orderedTrajectory(messages, buildActivityPresentation(messages))

        // 文件回执替代同一调用的通用节点，后续无文件回执的工具仍保留。
        assertEquals(listOf(TrajectoryEntry.File(edit), TrajectoryEntry.Tool(read, null)), rows)
    }

    @Test
    fun `执行记录在历史替换实时活动后仍然接收新增工具`() {
        val original = message(toolEvents = listOf(ToolProgressEvent(callId = "running-call")))
        val opened = activity(original, isStreaming = true).copy(key = "live")
        val settled = activity(original, message(toolEvents = listOf(ToolProgressEvent(callId = "new-call"))))
            .copy(key = "history", turnId = "turn")
        val unrelated = activity(message(toolEvents = listOf(ToolProgressEvent(callId = "other-call"))))
            .copy(key = "other")

        // 首次打开实时记录时，回合 ID 可能尚未可用；调用 ID 可以跨回补识别本段。
        assertEquals(settled, currentActivityForRecord(opened, listOf(unrelated, settled)))
        assertEquals(opened, currentActivityForRecord(opened, listOf(unrelated)))
    }

    @Test
    fun `查看上一轮子代理的结果从上方接入主线`() {
        val event = ToolProgressEvent(callId = "check", name = "subagent", arguments = buildJsonObject {
            put("action", "check")
            put("task_id", "previous-task")
        })
        val rows = listOf(TrajectoryEntry.Reasoning("Check the artifact"), TrajectoryEntry.Tool(event, null))
        val geometry = trajectoryGeometry(rows)

        // 这轮只消费旧任务的结果，因此入边跨过思考行，终点在主线上。
        val incoming = geometry.first().rails.single()
        assertTrue(incoming.inherited)
        assertTrue(incoming.mergeAtNode)
        assertEquals(1, incoming.lastRow)
        assertEquals(incoming.lane, geometry.last().mergeLane)
        assertEquals(-1, geometry.last().nodeLane)
    }

    @Test
    fun `并行分支各自等回执再合拢且停止不画汇合线`() {
        val first = ToolProgressEvent(callId = "first", name = "read_file", phase = "start", batchId = "batch")
        val second = first.copy(callId = "second", phase = "end")
        val entries = listOf(TrajectoryEntry.Tool(first, null), TrajectoryEntry.Tool(second, null))

        // 并行兄弟可独立完成；失败和停止不会沿用正在运行的分支形态。
        val live = trajectoryGeometry(entries, active = true).first().rails
        assertEquals(listOf(TrajectoryOutcome.Open, TrajectoryOutcome.Settled), live.map { it.outcome })
        assertFalse(live[0].merges)
        assertTrue(live[1].merges)
        assertEquals(TrajectoryOutcome.Stopped, trajectoryGeometry(entries, stopped = true).first().rails[0].outcome)
        val failed = listOf(TrajectoryEntry.Tool(first.copy(phase = "error"), null), entries[1])
        assertEquals(TrajectoryOutcome.Error, trajectoryGeometry(failed).first().rails[0].outcome)
    }

    @Test
    fun `后台子代理在父工具返回后仍跟踪任务独立状态`() {
        val task = ToolProgressEvent(
            callId = "create", name = "subagent", phase = "end",
            arguments = buildJsonObject { put("action", "create") },
            result = JsonPrimitive("Subagent [QA] started (id: task-one)."),
        )
        val entries = listOf(TrajectoryEntry.Tool(task, null), TrajectoryEntry.Reasoning("Waiting"))
        val running = SubagentActivityStatus("task-one", "running")
        val failed = running.copy(state = "error")
        // 父回合结束不等于子代理结束；明确失败后整条支线停止发光。
        assertEquals(TrajectoryOutcome.Open,
            trajectoryGeometry(entries, subagentActivity = mapOf(running.taskId to running)).last().rails.single().outcome)
        assertEquals(TrajectoryOutcome.Error,
            trajectoryGeometry(entries, subagentActivity = mapOf(failed.taskId to failed)).last().rails.single().outcome)
    }

    @Test
    fun `命令等待收到标准取消回执时支线截断`() {
        val launch = ToolProgressEvent(
            callId = "exec", name = "exec", phase = "end",
            result = JsonPrimitive("Process running. session_id: 012345abcdef\nRuntime remaining: unlimited\nElapsed: 0.5s\nInitial wait ended; session remains active."),
        )
        val wait = ToolProgressEvent(
            callId = "wait", name = "exec_session", phase = "error",
            arguments = buildJsonObject { put("session_id", "012345abcdef") },
            error = JsonPrimitive("Tool execution cancelled"),
        )
        val entries = listOf(TrajectoryEntry.Tool(launch, null), TrajectoryEntry.Tool(wait, null))

        // 取消回执可能没有 Exit code，仍要认出原命令并保留停止端帽。
        val branch = trajectoryGeometry(entries).last().rails.single()
        assertEquals(TrajectoryOutcome.Stopped, branch.outcome)
        assertFalse(branch.merges)
    }

    @Test
    fun `相邻被动等待合到命令行且沿主线显示`() {
        val start = TrajectoryEntry.Tool(ToolProgressEvent(
            callId = "exec", name = "exec", phase = "end",
            result = JsonPrimitive("Process running. session_id: 012345abcdef\nRuntime remaining: unlimited\nElapsed: 0.5s\nInitial wait ended; session remains active."),
        ), null)
        val wait = TrajectoryEntry.Tool(ToolProgressEvent(
            callId = "wait", name = "exec_session", phase = "error",
            arguments = buildJsonObject { put("session_id", "012345abcdef") },
            error = JsonPrimitive("Tool execution cancelled"),
        ), null)

        // 启动提供命令与 ID，等待结果决定行状态；中间有事件或后面仍有等待则保留各行。
        val folded = foldAdjacentExec(listOf(start, wait))
        assertEquals(listOf(start.copy(followUp = wait.event)), folded)
        assertTrue(trajectoryGeometry(folded, stopped = true).single().rails.isEmpty())
        val intervening = listOf(start, TrajectoryEntry.Reasoning("Other work"), wait)
        assertEquals(intervening, foldAdjacentExec(intervening))
        val repeated = listOf(start, wait, wait.copy(event = wait.event.copy(callId = "later")))
        assertEquals(repeated, foldAdjacentExec(repeated))
        val stop = wait.copy(event = wait.event.copy(arguments = buildJsonObject {
            put("session_id", "012345abcdef")
            put("terminate", true)
        }))
        assertEquals(listOf(start, stop), foldAdjacentExec(listOf(start, stop)))
    }

    @Test
    fun `相同路径使用整轮 diff 且不伪造旧记录的净变更`() {
        val first = UiFileEdit(callId = "a", tool = "apply_patch", path = "a.kt", status = "done", added = 8)
        val next = first.copy(callId = "b", added = 1,
            turnDiff = UiTurnFileDiff(added = 9, diff = UiFileDiff("unified", text = "net")))
        fun row(last: UiFileEdit): TrajectoryEntry.File {
            val messages = listOf(message(fileEdits = listOf(first)), message(fileEdits = listOf(last)))
            return orderedTrajectory(messages, buildActivityPresentation(messages)).single() as TrajectoryEntry.File
        }

        // 单次布尔标记与首见 ID 保持稳定；整轮内容由服务器提供。
        assertEquals(9, row(next).edit.added)
        assertEquals("net", row(next).edit.diff?.text)
        assertEquals("a", row(next).edit.callId)
        val legacy = row(next.copy(turnDiff = null))
        assertTrue(legacy.netUnavailable)
        assertEquals(0, legacy.edit.added)
        assertEquals(null, legacy.edit.diff)
    }

    @Test
    fun `终端只使用 Gateway 尾部的退出码与等待状态`() {
        val command = ToolProgressEvent(name = "exec", phase = "end")
        val exit = command.copy(result = JsonPrimitive("stdout\nExit code: 7\nElapsed: 0.1s")).terminalObservation()
        assertEquals(TerminalIssue.NonzeroExit, exit.issue)
        assertEquals("stdout", exit.output)
        assertFalse(command.copy(result = JsonPrimitive("Exit code: 7\nmore output")).terminalObservation().terminal)
        // 等待超时只表示当前观测结束，不能把仍在运行的进程错误归为已退出。
        val running = command.copy(result = JsonPrimitive(
            "Process running. session_id: 012345abcdef\nRuntime remaining: unlimited" +
                "\nElapsed: 0.5s\nWait timed out after 0.5s; session remains active.",
        )).terminalObservation()
        assertEquals(TerminalIssue.WaitTimeout, running.issue)
        assertFalse(running.terminal)
    }

    @Test
    fun `被动轮询可批量折叠但失败结果始终保留`() {
        val query = ToolProgressEvent(name = "exec_session", phase = "end",
            arguments = buildJsonObject { put("session_id", "012345abcdef") },
            result = JsonPrimitive("Process running. session_id: 012345abcdef\nRuntime remaining: unlimited\nElapsed: 0.5s"),
        )
        val checks = List(5) { TrajectoryEntry.Tool(query.copy(callId = "check-$it"), null) }
        assertEquals(5, (foldPassiveExecChecks(checks).single() as TrajectoryEntry.CommandChecks).count)
        val failure = TrajectoryEntry.Tool(query.copy(phase = "error", error = JsonPrimitive("failure")), null)
        val rows = foldPassiveExecChecks(checks + failure)
        assertEquals(2, rows.size)
        assertEquals(failure, rows.last())
    }

    @Test
    fun `同批次标识不能跨过其他轨迹行`() {
        val first = ToolProgressEvent(name = "read_file", batchId = "batch", phase = "end")
        val entries = listOf(TrajectoryEntry.Tool(first, null), TrajectoryEntry.Reasoning("Between"),
            TrajectoryEntry.Tool(first.copy(callId = "second"), null))
        // 即使标识相同，中间的推理也结束当前连续批次。
        assertTrue(trajectoryGeometry(entries).all { it.rails.isEmpty() })
    }

    @Test
    fun `品牌颜色解析与首字母缩写符合 WebUI 回退规则`() {
        // 合法 3/6/8 位十六进制颜色均可解析，非法字符串返回 null 交由默认支线色兜底。
        assertEquals(parseBrandColorHex("#112233"), parseBrandColorHex("#123"))
        assertEquals(androidx.compose.ui.graphics.Color(0xFFE7862D), parseBrandColorHex("#E7862D"))
        assertEquals(androidx.compose.ui.graphics.Color(0x80E7862D), parseBrandColorHex("#80E7862D"))
        assertEquals(null, parseBrandColorHex("not-a-color"))
        assertEquals(null, parseBrandColorHex(""))
        assertEquals("GC", capabilityInitials("GitHub CLI"))
        assertEquals("GH", capabilityInitials("gh"))
        assertEquals("", capabilityInitials("   "))
    }

    @Test
    fun `首次扫屏时长与节点行错峰节奏随行数自适应`() {
        assertEquals(320, initialSweepDurationMs(1))
        assertEquals(520, initialSweepDurationMs(16))
        assertEquals(290, incrementalGrowthDurationMs(1))
        assertEquals(390, incrementalGrowthDurationMs(5))
        assertEquals(0, initialRowSweepDelayMs(0, 4))

        val reasoning = TrajectoryEntry.Reasoning("分析中")
        val spawn = TrajectoryEntry.Tool(
            ToolProgressEvent(
                callId = "spawn-1",
                name = "spawn",
                phase = "end",
                arguments = buildJsonObject { put("label", "worker") },
            ),
            elapsedMs = null,
        )
        val entries = listOf(reasoning, spawn)
        val geometry = trajectoryGeometry(entries, active = true)
        val (schedule, _) = computeTrajectoryMotionSchedule(entries, geometry, previous = null)

        assertEquals(320, schedule.stemDurationMs)
        // 首次扫屏时，主线节点延迟 = 扫屏偏移 + 35，侧轨节点延迟 = 扫屏偏移 + 115。
        assertEquals(35, schedule.rowNodeDelays["event:0"])
        assertEquals(initialRowSweepDelayMs(1, 2) + 115, schedule.rowNodeDelays["tool:spawn-1"])
        assertEquals(0, schedule.rowTextDelays["event:0"])
        assertEquals(22, schedule.rowTextDelays["tool:spawn-1"])
    }

    @Test
    fun `实时多分支分叉由内向外错峰且同时汇合由外向内错峰`() {
        val baseNote = TrajectoryEntry.Reasoning("start")
        val baseEntries = listOf(baseNote)
        val (_, snapshot0) = computeTrajectoryMotionSchedule(
            baseEntries,
            trajectoryGeometry(baseEntries, active = true),
            previous = null,
        )

        val spawn0 = TrajectoryEntry.Tool(
            ToolProgressEvent(
                callId = "sp-0",
                name = "spawn",
                phase = "end",
                arguments = buildJsonObject { put("label", "a") },
                result = JsonPrimitive("Subagent [a] started (id: t-0)."),
            ),
            elapsedMs = null,
        )
        val spawn1 = TrajectoryEntry.Tool(
            ToolProgressEvent(
                callId = "sp-1",
                name = "spawn",
                phase = "end",
                arguments = buildJsonObject { put("label", "b") },
                result = JsonPrimitive("Subagent [b] started (id: t-1)."),
            ),
            elapsedMs = null,
        )
        val forkedEntries = listOf(baseNote, spawn0, spawn1)
        val (forkSchedule, snapshot1) = computeTrajectoryMotionSchedule(
            forkedEntries,
            trajectoryGeometry(forkedEntries, active = true),
            previous = snapshot0,
        )

        // 内轨 lane=0 先分叉（0ms），外轨 lane=1 滞后 50ms。
        assertEquals(0, forkSchedule.branchForkDelays["subagent:sp-0"])
        assertEquals(50, forkSchedule.branchForkDelays["subagent:sp-1"])
        // 已锁存的首行保留初始延迟 35ms，不因增量更新被重置。
        assertEquals(35, forkSchedule.rowNodeDelays["event:0"])

        val check0 = TrajectoryEntry.Tool(
            ToolProgressEvent(
                callId = "chk-0",
                name = "subagent",
                phase = "end",
                arguments = buildJsonObject {
                    put("action", "check")
                    put("task_id", "t-0")
                },
            ),
            elapsedMs = null,
        )
        val check1 = TrajectoryEntry.Tool(
            ToolProgressEvent(
                callId = "chk-1",
                name = "subagent",
                phase = "end",
                arguments = buildJsonObject {
                    put("action", "check")
                    put("task_id", "t-1")
                },
            ),
            elapsedMs = null,
        )
        val mergedEntries = forkedEntries + listOf(check0, check1)
        val (mergeSchedule, _) = computeTrajectoryMotionSchedule(
            mergedEntries,
            trajectoryGeometry(mergedEntries, active = true),
            previous = snapshot1,
        )

        // 外轨 lane=1 先收拢（0ms），内轨 lane=0 滞后 55ms。
        assertEquals(0, mergeSchedule.branchMergeDelays["subagent:sp-1"])
        assertEquals(55, mergeSchedule.branchMergeDelays["subagent:sp-0"])
        assertEquals(165, mergeSchedule.rowNodeDelays["tool:chk-1"])
        assertEquals(55 + 165, mergeSchedule.rowNodeDelays["tool:chk-0"])
        // 既有分叉节点保留早先锁存的延迟。
        assertEquals(150, mergeSchedule.rowNodeDelays["tool:sp-0"])
        assertEquals(200, mergeSchedule.rowNodeDelays["tool:sp-1"])
    }

    /** 构造最小展示模型，避免测试被 Mapper 的排序和合并规则干扰。 */
    private fun activity(
        vararg messages: UiMessage,
        isStreaming: Boolean = false,
    ): ChatTimelineItem.AgentActivity =
        ChatTimelineItem.AgentActivity(
            key = "activity:test",
            messages = messages.toList(),
            turnId = null,
            turnLatencyMs = null,
            startedAtMs = null,
            isStreaming = isStreaming,
        )

    /** 只填充本组测试关心的 Activity 字段，其余传输字段保持稳定默认值。 */
    private fun message(
        role: String = "assistant",
        content: String = "",
        kind: String? = "trace",
        reasoning: String? = null,
        toolEvents: List<ToolProgressEvent>? = null,
        fileEdits: List<UiFileEdit>? = null,
    ): UiMessage =
        UiMessage(
            id = "message:test",
            role = role,
            content = content,
            kind = kind,
            createdAt = 1L,
            reasoning = reasoning,
            toolEvents = toolEvents,
            fileEdits = fileEdits,
        )
}
