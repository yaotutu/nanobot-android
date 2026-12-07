package com.nanobot.android.standby

import android.Manifest
import android.animation.ValueAnimator
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Done
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.unit.IntSize
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nanobot.android.BuildConfig
import com.nanobot.android.R
import com.nanobot.android.core.network.GatewayVoiceClient
import com.nanobot.android.feature.chat.ChatViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun StandbyScreen(
    chatViewModel: ChatViewModel,
    gatewayVoice: GatewayVoiceClient,
    voiceChatId: String?,
    pinned: Boolean,
    wakeEnabled: Boolean,
    connectionReady: Boolean,
    sessionFailed: Boolean,
    boundConversationMissing: Boolean,
    voicePrompt: String,
    onRetrySession: () -> Unit,
    onExit: () -> Unit,
) {
    val context = LocalContext.current
    val chat by chatViewModel.state.collectAsStateWithLifecycle()
    // ChatViewModel 由两个页面共享，切页后一帧仍可能持有旧会话，必须逐项匹配专用绑定。
    val targetReady = isStandbyVoiceTarget(voiceChatId, chat.chatId, chat.sessionKey)
    val scope = rememberCoroutineScope()
    val recorder = remember { StandbyLiveRecorder() }
    val speech = remember(context) { GatewaySpeechPlayback(context.cacheDir) }
    var voice by remember { mutableStateOf(StandbyVoice.Idle) }
    var wakeUnavailable by remember { mutableStateOf(false) }
    fun hasMicrophonePermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    var microphoneAllowed by remember { mutableStateOf(hasMicrophonePermission()) }
    var wakePermissionRequested by rememberSaveable { mutableStateOf(false) }
    // 只在关键词命中且录音接管成功后标记。手动录音沿用普通监听反馈。
    var wokenRecording by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var reply by remember { mutableStateOf<String?>(null) }
    var transcript by remember { mutableStateOf("") }
    var transcriptConfirmed by remember { mutableStateOf(false) }
    var previewJob by remember { mutableStateOf<Job?>(null) }
    var voiceJob by remember { mutableStateOf<Job?>(null) }
    var captureSession by remember { mutableStateOf<String?>(null) }
    var voiceGeneration by remember { mutableIntStateOf(0) }
    fun cancelVoice() {
        // 旧播报的清理协程可能晚于新录音开始，先废止旧一轮的界面回写。
        voiceGeneration++
        previewJob?.cancel()
        previewJob = null
        voiceJob?.cancel()
        voiceJob = null
        recorder.cancel()
        speech.stop()
        // 取消只收起本轮界面，未发送的转写不会写入会话历史。
        captureSession = null
        wokenRecording = false
        voice = StandbyVoice.Idle
    }
    DisposableEffect(speech, recorder) {
        onDispose {
            previewJob?.cancel()
            voiceJob?.cancel()
            recorder.cancel()
            speech.close()
        }
    }

    fun finishRecording() {
        val session = captureSession ?: return
        captureSession = null
        wokenRecording = false
        // 停止预览后，仅最终完整录音能更新文本和发送会话。
        previewJob?.cancel()
        previewJob = null
        voice = StandbyVoice.Processing
        val captureTimer = voiceJob
        val requestGeneration = voiceGeneration
        voiceJob = scope.launch {
            captureTimer?.cancel()
            try {
                val recording = recorder.finish()
                // 转写走语音服务，回复仍从进入时绑定的 Nanobot 会话获取。
                val answer = chatViewModel.answerStandbyRecording(recording, session, voicePrompt) { data ->
                    gatewayVoice.transcribe(data).also {
                        if (voiceGeneration == requestGeneration && it.isNotBlank()) {
                            transcript = it
                            transcriptConfirmed = true
                        }
                    }
                }
                if (voiceGeneration != requestGeneration) return@launch
                reply = answer
                val audio = gatewayVoice.synthesize(answer)
                if (voiceGeneration != requestGeneration) return@launch
                speech.play(audio) {
                    if (voiceGeneration == requestGeneration) voice = StandbyVoice.Speaking
                }
            } catch (_: TimeoutCancellationException) {
                if (voiceGeneration == requestGeneration) {
                    // 回复已到达时单独提示播报失败；正文仍可在语音会话历史里查看。
                    error = if (reply == null) R.string.standby_voice_failed else R.string.standby_playback_failed
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (voiceGeneration == requestGeneration) {
                    error = if (reply == null) R.string.standby_voice_failed else R.string.standby_playback_failed
                }
            } finally {
                if (voiceGeneration == requestGeneration) voice = StandbyVoice.Idle
            }
        }
    }

    fun beginRecording(wake: StandbyLiveRecorder.WakeWindow? = null, endMs: Long = 0L) {
        if (voice != StandbyVoice.Idle || chat.activeTurnId != null) return
        val session = chat.sessionKey
        if (session == null || !targetReady || !connectionReady) return
        error = null
        try {
            if (wake == null) {
                // 手动点按也可从唤醒监测切到录音，不把待机缓冲送给 ASR。
                recorder.cancel()
                recorder.start(scope)
            } else {
                recorder.beginAfterWake(wake, endMs)
            }
        } catch (_: Exception) {
            error = R.string.standby_voice_failed
            return
        }
        reply = null
        transcript = ""
        transcriptConfirmed = false
        captureSession = session
        // 录音立即接管唤醒词后的缓冲。视觉确认与采集并行，用户可以直接接着说。
        wokenRecording = wake != null
        voice = StandbyVoice.Listening
        val generation = voiceGeneration
        previewJob = scope.launch {
            // 上游必须收到完整音频容器。每次提交一个逐渐增长的快照以保留上下文，
            // 同时限制到一条在途请求，预览失败也不会中止麦克风采集。
            var lastDuration = 0L
            while (isActive) {
                delay(1_500)
                val sample = recorder.preview() ?: continue
                if (sample.durationMs - lastDuration < 800) continue
                lastDuration = sample.durationMs
                try {
                    val text = withTimeoutOrNull(5_000) { gatewayVoice.transcribe(sample.dataUrl) }
                    if (voiceGeneration == generation && voice == StandbyVoice.Listening && !text.isNullOrBlank()) {
                        transcript = text
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // 保留上一次可用预览；最终提交仍会独立转写完整录音。
                }
            }
        }
        // 先检测到发声才允许静音结束。空录音等八秒回待机，长录音仍有上限。
        voiceJob = scope.launch {
            var ticks = 0
            while (ticks++ < 193) {
                delay(150L)
                when (recorder.endState()) {
                    StandbyLiveRecorder.EndState.Silence -> {
                        finishRecording()
                        return@launch
                    }
                    StandbyLiveRecorder.EndState.Empty -> {
                        cancelVoice()
                        return@launch
                    }
                    StandbyLiveRecorder.EndState.Continue -> Unit
                }
            }
            finishRecording()
        }
    }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        microphoneAllowed = granted
        if (granted) beginRecording() else error = R.string.standby_microphone_denied
    }
    fun startManualRecording() {
        if (hasMicrophonePermission()) beginRecording()
        else microphone.launch(Manifest.permission.RECORD_AUDIO)
    }
    LaunchedEffect(voiceChatId, chat.sessionKey, chat.chatId) {
        // 绑定变更时立即取消采集，避免上一窗口的转写短暂留在待机舞台。
        cancelVoice()
        reply = null
        transcript = ""
        error = null
    }
    val wakePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        microphoneAllowed = granted
        if (!granted) error = R.string.standby_microphone_denied
    }
    val view = LocalView.current
    val animate = remember { mutableStateOf(false) }
    val foreground = remember { mutableStateOf(false) }
    var gazeTarget by remember { mutableStateOf<Offset?>(null) }
    var tapSignal by remember { mutableIntStateOf(0) }
    var previewMotion by remember { mutableStateOf<StandbyMotion?>(null) }

    LifecycleResumeEffect(view) {
        // 只在前台的待机画面持续绘制；返回桌面、锁屏或系统弹层拿走活动焦点后停止角色动效。
        foreground.value = true
        microphoneAllowed = hasMicrophonePermission()
        animate.value = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ValueAnimator.areAnimatorsEnabled()
        } else {
            // Android 7 没有系统查询方法，使用同一动画时长设置保留减少动态效果的选择。
            Settings.Global.getFloat(view.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        }
        onPauseOrDispose {
            cancelVoice()
            animate.value = false
            foreground.value = false
            gazeTarget = null
            tapSignal = 0
        }
    }
    LaunchedEffect(foreground.value, wakeEnabled, microphoneAllowed) {
        // 默认开启只在首次进入前台待机时申请系统许可；拒绝后留一个手动麦克风入口。
        if (foreground.value && wakeEnabled && !microphoneAllowed && !wakePermissionRequested) {
            wakePermissionRequested = true
            wakePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    LaunchedEffect(foreground.value, wakeEnabled, microphoneAllowed, wakeUnavailable, voice, voiceChatId, targetReady, connectionReady, chat.activeTurnId) {
        if (!foreground.value || !wakeEnabled || !microphoneAllowed || wakeUnavailable || voice != StandbyVoice.Idle ||
            !targetReady || !connectionReady || chat.activeTurnId != null) return@LaunchedEffect
        try {
            recorder.start(scope, armed = true)
            var failures = 0
            while (isActive) {
                delay(450)
                val sample = recorder.wakeWindow() ?: continue
                try {
                    val match = gatewayVoice.wakeEndMs(sample.recording.dataUrl)
                    failures = 0
                    if (match != null) {
                        beginRecording(sample, match)
                        return@LaunchedEffect
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // 暂停当前页面的监听，保留设置开关和手动录音入口。
                    if (++failures >= 3) throw IllegalStateException("wake_service_unavailable")
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            wakeUnavailable = true
            error = R.string.standby_wake_unavailable
        } finally {
            // 已命中时麦克风已由本轮录音接管，保留词后的连续音频。
            if (voice != StandbyVoice.Listening || captureSession == null) recorder.cancel()
        }
    }
    if (foreground.value) {
        DisposableEffect(view) {
            val previous = view.keepScreenOn
            // 模式开在桌面上时可以一直看见角色，离开以后还原页面自己的熄屏策略。
            view.keepScreenOn = true
            onDispose { view.keepScreenOn = previous }
        }
    }
    // 固定待机时消费系统返回，用户可通过右上角的显式关闭操作解除固定。
    BackHandler { if (!pinned) onExit() }

    val dialogue = updateTransition(voice != StandbyVoice.Idle, label = "standbyDialogue")
    val offsetProgress = dialogue.animateFloat(
        transitionSpec = { if (animate.value) tween(360, easing = FastOutSlowInEasing) else snap() },
        label = "standbyRolePosition",
    ) { active -> if (active) 1f else 0f }
    LaunchedEffect(dialogue.currentState, dialogue.targetState) {
        // 淡出期间保留最后一帧文字，动画结束后清理本轮内容，下一次唤醒从空面板开始。
        if (!dialogue.currentState && !dialogue.targetState) {
            transcript = ""
            reply = null
            transcriptConfirmed = false
        }
    }

    val roleLabel = stringResource(R.string.app_name)
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(Color(0xFF10191D))
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        // 宽窗口把角色和对话分到左右。窄窗口给下方对话留出高度，避免转写覆盖角色。
        val wide = maxWidth >= 600.dp && maxWidth > maxHeight
        val panelWidth = if (wide) maxWidth * .48f else maxWidth
        val textMaxHeight = maxHeight * if (wide) .58f else .27f
        val stageWidth = if (wide) maxWidth - panelWidth else maxWidth
        // 录音开始和转写增长都保持同一舞台尺寸，避免竖屏角色来回跳动。
        val stageHeight = if (wide) maxHeight else maxHeight * .53f
        val side = (minOf(stageWidth, stageHeight) * .86f).coerceAtMost(520.dp)
        val activeX = if (wide) -(panelWidth / 2) else 0.dp
        val activeY = if (wide) 0.dp else -(maxHeight * .22f)
        // 同一个角色和 Canvas 从中心移到目标位置。窄屏向上退让，避免与对话面板重叠。
        Box(
            Modifier.align(Alignment.Center)
                .offset {
                    IntOffset(
                        (activeX * offsetProgress.value).roundToPx(),
                        (activeY * offsetProgress.value).roundToPx(),
                    )
                }
                .size(side),
        ) {
            StandbyMascot(
                motion = (if (voice == StandbyVoice.Idle) previewMotion else null) ?: voice.mascotMotion(),
                running = animate.value && foreground.value,
                tap = tapSignal,
                wakeAcknowledged = wokenRecording,
                voice = voice,
                voiceWaveform = when (voice) {
                    StandbyVoice.Listening -> recorder::voiceWaveform
                    StandbyVoice.Speaking -> speech::voiceWaveform
                    // 只有可见的录音和播报绘制声纹，候唤醒和思考期间不读取音频包络。
                    else -> { { QuietVoiceWaveform } }
                },
                gaze = gazeTarget,
                modifier = Modifier.matchParentSize(),
            )
            // 触控层统一接收无障碍点按和拖动，下面的 Canvas 只绘制角色。
            Box(
                Modifier.matchParentSize()
                    .semantics { contentDescription = roleLabel }
                    .clickable(interactionSource = null, indication = null, role = Role.Button) {
                        tapSignal++
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { gazeTarget = normalizedGaze(it, size) },
                            onDragEnd = { gazeTarget = null },
                            onDragCancel = { gazeTarget = null },
                        ) { change, _ ->
                            change.consume()
                            gazeTarget = normalizedGaze(change.position, size)
                        }
                    },
            )
        }
        val status = when (voice) {
            StandbyVoice.Idle -> null
            StandbyVoice.Listening -> if (wokenRecording) R.string.standby_wake_acknowledged
                else R.string.standby_listening
            StandbyVoice.Processing -> when {
                reply != null -> R.string.standby_preparing_audio
                transcriptConfirmed -> R.string.standby_waiting_reply
                else -> R.string.standby_confirming_audio
            }
            StandbyVoice.Speaking -> R.string.standby_speaking
        }
        dialogue.AnimatedVisibility(
            visible = { it },
            // 横屏字幕与角色共享视觉中线，竖屏字幕位于角色下方；文字直接落在舞台上。
            modifier = Modifier.align(if (wide) Alignment.CenterEnd else Alignment.BottomCenter)
                .width(panelWidth),
            enter = fadeIn(if (animate.value) tween(250, delayMillis = 80) else snap()),
            exit = fadeOut(if (animate.value) tween(180) else snap()),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = if (wide) 28.dp else 24.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (status != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (voice == StandbyVoice.Processing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = Color(0xFFFFC484),
                                strokeWidth = 2.dp,
                            )
                        }
                        Text(
                            text = stringResource(status),
                            color = Color(0xFFBFCFCA),
                            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.labelLarge,
                        )
                        // 控制放在实时状态旁边。取消和结束语音都使用独立图标，不占据字幕下方。
                        if (voice == StandbyVoice.Listening || voice == StandbyVoice.Speaking) {
                            val listening = voice == StandbyVoice.Listening
                            IconButton(onClick = ::cancelVoice) {
                                Icon(
                                    if (listening) Icons.Rounded.Close else Icons.Rounded.Stop,
                                    contentDescription = stringResource(
                                        if (listening) R.string.standby_discard_voice else R.string.standby_stop_voice,
                                    ),
                                    tint = Color(0xFFBFCFCA),
                                )
                            }
                            if (listening) {
                                IconButton(onClick = ::finishRecording) {
                                    Icon(
                                        Icons.Rounded.Done,
                                        contentDescription = stringResource(R.string.standby_send_voice),
                                        tint = Color(0xFFFFC484),
                                    )
                                }
                            }
                        }
                    }
                }
                if (transcript.isNotBlank() || reply != null) {
                    val scroll = rememberScrollState()
                    // 转写增长时仅滚动内容，角色位置由语音阶段决定，避免每一段预览都触发移动。
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = textMaxHeight)
                            .verticalScroll(scroll, reverseScrolling = true),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        if (transcript.isNotBlank()) {
                            StandbyDialogueLine(
                                label = R.string.standby_you,
                                text = transcript,
                                assistant = false,
                            )
                        }
                        reply?.let { StandbyDialogueLine(R.string.app_name, it, assistant = true) }
                    }
                }
            }
        }
        if (voice == StandbyVoice.Idle) {
            val idleStatus = error ?: when {
                !connectionReady -> R.string.standby_voice_connecting
                boundConversationMissing -> R.string.standby_voice_binding_missing
                sessionFailed -> R.string.standby_voice_session_failed
                !targetReady -> R.string.standby_voice_session_loading
                wakeEnabled && !microphoneAllowed && wakePermissionRequested -> R.string.standby_microphone_denied
                else -> null
            }
            val showMicrophone = targetReady && connectionReady && chat.activeTurnId == null &&
                (!wakeEnabled || !microphoneAllowed || wakeUnavailable)
            // 平时只留居中角色。关闭唤醒或权限/服务不可用时才显示小麦克风作为备用入口。
            if (idleStatus != null || showMicrophone) {
                Row(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    idleStatus?.let { label ->
                        Text(
                            text = stringResource(label),
                            color = if (error != null) Color(0xFFFFB6A7) else Color(0xFFBFCFCA),
                            modifier = Modifier.weight(1f, fill = false)
                                .semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    if (sessionFailed && connectionReady || wakeUnavailable && wakeEnabled) {
                        TextButton(onClick = {
                            if (sessionFailed) onRetrySession()
                            else {
                                error = null
                                wakeUnavailable = false
                            }
                        }) {
                            Text(stringResource(R.string.standby_voice_retry), color = Color(0xFFDFEBE4))
                        }
                    }
                    if (showMicrophone) {
                        IconButton(onClick = ::startManualRecording) {
                            Icon(
                                Icons.Rounded.Mic,
                                contentDescription = stringResource(R.string.standby_start_voice),
                                tint = Color(0xFFFFC484),
                            )
                        }
                    }
                }
            }
        }
        if (BuildConfig.DEBUG) {
            StandbyMotionPreview(
                motion = previewMotion,
                onMotionChange = { previewMotion = it },
                active = foreground.value && voice == StandbyVoice.Idle,
                modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
            )
        }
        if (pinned) {
            TextButton(
                onClick = onExit,
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            ) {
                Text(stringResource(R.string.standby_disable_mode), color = Color(0xFFDFEBE4))
            }
        } else IconButton(
            onClick = onExit,
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
        ) {
            Icon(
                Icons.Rounded.Close,
                contentDescription = stringResource(R.string.standby_exit),
                tint = Color(0xFFBAC6C7),
            )
        }
    }
}


/** 目标必须是本机为当前认证身份持久化的正式语音窗口。 */
internal fun isStandbyVoiceTarget(voiceChatId: String?, chatId: String?, sessionKey: String?): Boolean =
    voiceChatId != null && chatId == voiceChatId && sessionKey == "websocket:$voiceChatId"

@Composable
private fun StandbyDialogueLine(label: Int, text: String, assistant: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        // 回答和转写由字号、明度与说话者标记区分，长文本仍在同一字幕列里阅读。
        Text(stringResource(label), color = Color(0xFF9AAEAB), style = MaterialTheme.typography.labelMedium)
        Text(
            text = text,
            color = if (assistant) Color(0xFFF1F5F2) else Color(0xFFC7D5CF),
            style = if (assistant) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
        )
    }
}

// 把拖动位置映射到角色坐标，窗口变化或手指越过舞台边缘时视线偏移仍受动画舞台约束。
private fun normalizedGaze(position: Offset, size: IntSize): Offset = Offset(
    x = (position.x * 2f / size.width - 1f).coerceIn(-1f, 1f),
    y = (position.y * 2f / size.height - 1f).coerceIn(-1f, 1f),
)

internal enum class StandbyVoice { Idle, Listening, Processing, Speaking }
