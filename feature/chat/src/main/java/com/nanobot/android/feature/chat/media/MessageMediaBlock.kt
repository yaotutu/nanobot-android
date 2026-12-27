package com.nanobot.android.feature.chat.media

import com.nanobot.android.feature.chat.R
import com.nanobot.android.feature.chat.ui.MessageList
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.widget.Toast
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.nanobot.android.core.model.UiMediaAttachment
import com.nanobot.android.core.model.UiMessage
import kotlin.io.encoding.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val MEDIA_PROGRESS_REFRESH_MS = 250L
private const val FULL_SCREEN_IMAGE_DECODE_EDGE = 2048

private data class TimelineImage(
    val slot: Int,
    val url: String,
    val name: String?,
    val localPreviewUrl: String? = null,
)

/**
 * 时间轴媒体的轻量互斥协调器。
 *
 * 每个可见附件仍然持有自己的播放器，这个对象只记录“当前允许播放的附件 ID”。新附件开始播放时，
 * 其他附件观察到 ID 变化后立即暂停。它由单个 [MessageList] 持有，不进入 ViewModel，也不会把播放器
 * 或临时 URL 泄漏到全局状态。
 */
@Stable
internal class TimelinePlaybackCoordinator {
    var activeAttachmentId by mutableStateOf<String?>(null)
        private set

    fun activate(attachmentId: String) {
        activeAttachmentId = attachmentId
    }

    fun clearIfActive(attachmentId: String) {
        if (activeAttachmentId == attachmentId) activeAttachmentId = null
    }
}

/** 渲染消息携带的图片、音频、视频与普通附件。 */
@Composable
internal fun MessageMediaBlock(
    message: UiMessage,
    resolveUrl: (String) -> String,
    playbackCoordinator: TimelinePlaybackCoordinator,
    modifier: Modifier = Modifier,
) {
    val images =
        remember(message.images, message.media) {
            buildList {
                message.images.orEmpty().forEachIndexed { index, image ->
                    image.url?.takeIf(String::isNotBlank)?.let { url ->
                        if (inferTimelineMediaKind(url = url, name = image.name) == "image") {
                            add(TimelineImage(index, url, image.name))
                        }
                    }
                }
                val firstMediaSlot = message.images.orEmpty().size
                message.media.orEmpty().forEachIndexed { index, media ->
                    media.url?.takeIf(String::isNotBlank)?.let { url ->
                        if (
                            inferTimelineMediaKind(
                                declaredKind = media.kind,
                                url = url,
                                name = media.name,
                            ) == "image"
                        ) {
                            add(TimelineImage(firstMediaSlot + index, url, media.name, media.localPreviewUrl))
                        }
                    }
                }
            }.distinctBy { it.url }
        }
    val attachments =
        remember(message.images, message.media) {
            buildList {
                // 旧服务端把所有 media_urls 都序列化成 UiImage。根据 name/url 重新判断后，WAV
                // 等非图片媒体必须回到附件播放器，不能继续交给 Coil 形成破图。
                message.images.orEmpty().forEach { image ->
                    image.url?.takeIf(String::isNotBlank)?.let { url ->
                        val kind = inferTimelineMediaKind(url = url, name = image.name)
                        if (kind != "image") {
                            add(UiMediaAttachment(kind = kind, url = url, name = image.name))
                        }
                    }
                }
                message.media.orEmpty().forEach { media ->
                    val kind =
                        inferTimelineMediaKind(
                            declaredKind = media.kind,
                            url = media.url,
                            name = media.name,
                        )
                    if (kind != "image") add(media.copy(kind = kind))
                }
            }.distinctBy { Triple(it.kind, it.url, it.name) }
        }
    // 大图按附件位置读取当前来源。回执换地址时，已打开的大图与缩略图仍跟踪同一张图片。
    var previewSlot by remember(message.id) { mutableStateOf<Int?>(null) }

    if (images.isEmpty() && attachments.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 单图使用独立缩略图宽度上限。双列始终等宽，平板上每列最多 200dp，避免多图把聊天列铺满。
        images.chunked(2).forEach { rowImages ->
            Row(
                modifier = if (images.size == 1) Modifier else Modifier.widthIn(max = 408.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowImages.forEach { image ->
                    TimelineImageThumbnail(
                        image = image,
                        resolvedUrl = resolveUrl(image.url),
                        onOpen = { previewSlot = image.slot },
                        modifier = if (images.size == 1) Modifier else Modifier.weight(1f),
                    )
                }
                // 双列网格最后一行只有一张图时保留另一列空位，避免单图突然拉伸到不同宽度。
                if (rowImages.size == 1 && images.size > 1) Box(Modifier.weight(1f))
            }
        }

        attachments.forEachIndexed { index, attachment ->
            val resolvedUrl = attachment.url?.takeIf(String::isNotBlank)?.let(resolveUrl)
            val attachmentId = "${message.id}:$index:${attachment.kind}:${attachment.url.orEmpty()}"
            when {
                attachment.kind.startsWith("audio", ignoreCase = true) ->
                    AudioAttachmentPlayer(
                        attachment = attachment,
                        attachmentId = attachmentId,
                        resolvedUrl = resolvedUrl,
                        playbackCoordinator = playbackCoordinator,
                    )
                attachment.kind.startsWith("video", ignoreCase = true) ->
                    VideoAttachmentCard(
                        attachment = attachment,
                        attachmentId = attachmentId,
                        resolvedUrl = resolvedUrl,
                        playbackCoordinator = playbackCoordinator,
                    )
                else -> FileAttachmentTile(attachment = attachment, resolvedUrl = resolvedUrl)
            }
        }
    }

    images.firstOrNull { it.slot == previewSlot }?.let { image ->
        FullScreenImagePreview(
            resolvedUrl = resolveUrl(image.url),
            name = image.name,
            localPreviewUrl = image.localPreviewUrl,
            onDismiss = { previewSlot = null },
        )
    }
}

@Composable
private fun TimelineImageThumbnail(
    image: TimelineImage,
    resolvedUrl: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 本地预览仍跟随同一附件，服务端回执替换地址时保留已读到的缩略图比例。
    ChatImageThumbnail(
        imageKey = image.localPreviewUrl ?: resolvedUrl,
        onOpen = onOpen,
        modifier = modifier,
    ) { decodeEdge, onImageSize ->
        TimelineImageContent(
            resolvedUrl = resolvedUrl,
            name = image.name,
            localPreviewUrl = image.localPreviewUrl,
            scale = ContentScale.Fit,
            errorColor = MaterialTheme.colorScheme.onSurfaceVariant,
            decodeEdge = decodeEdge,
            onImageSize = onImageSize,
        )
    }
}

@Composable
private fun TimelineImageContent(
    resolvedUrl: String,
    name: String?,
    localPreviewUrl: String?,
    scale: ContentScale,
    errorColor: Color,
    modifier: Modifier = Modifier,
    imageModifier: Modifier = Modifier,
    decodeEdge: Int? = null,
    onImageSize: (Size) -> Unit = {},
) {
    val remoteUrl = resolvedUrl.takeUnless { it.startsWith("data:image/", ignoreCase = true) }
    val localUrl = localPreviewUrl ?: resolvedUrl.takeIf { remoteUrl == null }
    var remoteLoaded by remember(remoteUrl) { mutableStateOf(false) }
    var remoteFailed by remember(remoteUrl) { mutableStateOf(false) }
    var localFailed by remember(localUrl) { mutableStateOf(false) }
    val description = name ?: stringResource(R.string.media_image)
    Box(
        modifier = modifier.fillMaxSize().semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        // 本地与远端加载独立，回执先于首帧、快速打开大图或远端失败都可以继续解码本地图。
        // 远端绘制成功后退出本地分支，释放这一处显示使用的解码数据。
        if (localUrl != null && !remoteLoaded && !localFailed) {
            val bytes = rememberLocalImageBytes(localUrl)
            if (bytes != null) {
                AsyncImage(
                    model = timelineImageRequest(bytes, decodeEdge),
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().then(imageModifier),
                    contentScale = scale,
                    onSuccess = {
                        if (!remoteLoaded) {
                            val drawable = it.result.drawable
                            onImageSize(Size(drawable.intrinsicWidth.toFloat(), drawable.intrinsicHeight.toFloat()))
                        }
                    },
                    onError = { localFailed = true },
                )
            }
        }
        if (remoteUrl != null) {
            AsyncImage(
                model = timelineImageRequest(remoteUrl, decodeEdge),
                contentDescription = null,
                modifier = Modifier.fillMaxSize().then(imageModifier),
                contentScale = scale,
                onSuccess = {
                    // 签名图替换本地画面时同步更新尺寸，手势仍保留在同一预览窗口内。
                    remoteLoaded = true
                    val drawable = it.result.drawable
                    onImageSize(Size(drawable.intrinsicWidth.toFloat(), drawable.intrinsicHeight.toFloat()))
                },
                onError = { remoteFailed = true },
            )
        }
        if ((localUrl == null || localFailed) && (remoteUrl == null || remoteFailed)) {
            Text(
                text = stringResource(R.string.media_image_load_failed),
                modifier = Modifier.padding(12.dp),
                color = errorColor,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

@Composable
internal fun timelineImageRequest(data: Any, decodeEdge: Int?): Any {
    if (decodeEdge == null) return data
    val context = LocalContext.current
    // 聊天缩略图和全屏预览分别按自己的视口解码，避免超大附件独占内存。
    return remember(context, data, decodeEdge) {
        ImageRequest.Builder(context).data(data).size(decodeEdge).build()
    }
}

@Composable
private fun rememberLocalImageBytes(url: String): ByteArray? {
    var bytes by remember(url) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(url) {
        // Coil 2 可以解码字节数组，但没有 data URI fetcher。后台转换随预览退出取消，损坏数据交给加载失败状态。
        bytes = withContext(Dispatchers.Default) {
            val separator = url.indexOf(',')
            if (separator < 0 || !url.substring(0, separator).endsWith(";base64", ignoreCase = true)) {
                return@withContext byteArrayOf()
            }
            try {
                Base64.decode(url.substring(separator + 1))
            } catch (_: IllegalArgumentException) {
                byteArrayOf()
            }
        }
    }
    return bytes
}

/**
 * 音频采用紧凑的原生时间轴播放器，不伪造波形，也不扩展倍速、下载或分享能力。
 *
 * 播放器只在对应 LazyColumn 单元进入组合时创建，离开组合立即释放。进度轮询只用于刷新 UI；真实时长
 * 尚未从媒体容器解析出来时只显示当前进度，不使用占位时长误导用户。
 */
@Composable
private fun AudioAttachmentPlayer(
    attachment: UiMediaAttachment,
    attachmentId: String,
    resolvedUrl: String?,
    playbackCoordinator: TimelinePlaybackCoordinator,
) {
    if (resolvedUrl.isNullOrBlank()) {
        UnavailableAttachmentTile(attachment = attachment, icon = Icons.Rounded.MusicNote)
        return
    }

    val context = LocalContext.current
    val player =
        remember(resolvedUrl) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(resolvedUrl))
                prepare()
            }
        }
    var positionMs by remember(player) { mutableLongStateOf(0L) }
    var durationMs by remember(player) { mutableLongStateOf(0L) }
    var isPlaying by remember(player) { mutableStateOf(false) }
    var playbackFailed by remember(player) { mutableStateOf(false) }
    val isActive = playbackCoordinator.activeAttachmentId == attachmentId

    PausePlayerOnLifecycleStop(player) {
        playbackCoordinator.clearIfActive(attachmentId)
    }

    DisposableEffect(player, attachmentId) {
        val listener =
            object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) {
                    isPlaying = playing
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_ENDED) {
                        positionMs = player.duration.takeIf(::isKnownDuration) ?: 0L
                        playbackCoordinator.clearIfActive(attachmentId)
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    // 服务端可能用 application/octet-stream 返回音频。Media3 无法解析时稳定降级
                    // 为普通附件入口，而不是永久停留在一个不可操作的播放按钮上。
                    playbackFailed = true
                    playbackCoordinator.clearIfActive(attachmentId)
                }
            }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            playbackCoordinator.clearIfActive(attachmentId)
            player.release()
        }
    }

    LaunchedEffect(isActive, player, playbackFailed) {
        if (playbackFailed) return@LaunchedEffect
        // 互斥切换只暂停旧附件，保留其进度；用户再次播放时可以从原位置继续。
        if (!isActive && player.isPlaying) player.pause()
        while (true) {
            positionMs = player.currentPosition.coerceAtLeast(0L)
            durationMs = player.duration.takeIf(::isKnownDuration) ?: 0L
            isPlaying = player.isPlaying
            delay(MEDIA_PROGRESS_REFRESH_MS)
        }
    }

    if (playbackFailed) {
        FileAttachmentTile(attachment = attachment.copy(kind = "file"), resolvedUrl = resolvedUrl)
    } else {
        CompactAudioPlayer(
            name =
                attachment.name?.takeIf(String::isNotBlank)
                    ?: stringResource(R.string.media_audio),
            positionMs = positionMs,
            durationMs = durationMs,
            isPlaying = isPlaying,
            onTogglePlayback = {
                if (player.isPlaying) {
                    player.pause()
                    playbackCoordinator.clearIfActive(attachmentId)
                } else {
                    playbackCoordinator.activate(attachmentId)
                    // Media3 在 STATE_ENDED 时不会总是自动回到开头；显式归零保证再次
                    // 点击播放是“重新播放”，而不是停留在末尾没有反馈。
                    if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
                    player.play()
                }
            },
            onSeek = { value -> player.seekTo(value.toLong()) },
        )
    }
}

/**
 * 时间轴中的音频采用紧凑附件卡片，而不是占满整行的媒体控制面板。
 *
 * 280dp 上限保证它在 Assistant 文档流中保持“附件”而非“主内容”的视觉权重；父容器更窄时
 * 会自动收缩。播放键仍保留 48dp 触控区域，进度条只压缩视觉轨道和拇指，不牺牲核心操作。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CompactAudioPlayer(
    name: String,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    onTogglePlayback: () -> Unit,
    onSeek: (Float) -> Unit,
) {
    val boundedPosition = positionMs.coerceAtMost(durationMs.takeIf { it > 0L } ?: positionMs)
    val progressText =
        if (durationMs > 0L) {
            "${formatMediaTime(boundedPosition)} / ${formatMediaTime(durationMs)}"
        } else {
            formatMediaTime(boundedPosition)
        }
    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = MaterialTheme.colorScheme.outlineVariant

    Surface(
        // widthIn 必须位于 fillMaxWidth 之前：先把可用宽度封顶为 280dp，再让内部 Row
        // 填满这段紧凑宽度；如果顺序相反，组件会重新膨胀到整条时间轴。
        modifier = Modifier.widthIn(min = 208.dp, max = 280.dp).fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f)),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = onTogglePlayback) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription =
                        stringResource(if (isPlaying) R.string.media_pause else R.string.media_play),
                    tint = activeColor,
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = name,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = progressText,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                Slider(
                    value = boundedPosition.toFloat(),
                    onValueChange = onSeek,
                    valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(),
                    enabled = durationMs > 0L,
                    modifier = Modifier.fillMaxWidth().height(28.dp),
                    // Material 3 1.4 的默认 Slider 使用强调型高拇指，在聊天附件里会形成截图中
                    // 醒目的紫色竖条。这里保留标准 Slider 的手势和语义，只替换视觉轨道与拇指。
                    thumb = {
                        Box(
                            modifier =
                                Modifier.size(10.dp)
                                    .background(
                                        if (durationMs > 0L) activeColor else inactiveColor,
                                        CircleShape,
                                    )
                        )
                    },
                    track = { sliderState ->
                        val range = sliderState.valueRange
                        val span = (range.endInclusive - range.start).takeIf { it > 0f } ?: 1f
                        val fraction = ((sliderState.value - range.start) / span).coerceIn(0f, 1f)
                        Box(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .height(3.dp)
                                    .clip(CircleShape)
                                    .background(inactiveColor)
                        ) {
                            Box(
                                modifier =
                                    Modifier.fillMaxWidth(fraction)
                                        .fillMaxHeight()
                                        .background(activeColor)
                            )
                        }
                    },
                )
            }
        }
    }
}

/** 视频在时间轴中只展示稳定占位，不自动加载画面或开始播放；点击后进入沉浸式播放器。 */
@Composable
private fun VideoAttachmentCard(
    attachment: UiMediaAttachment,
    attachmentId: String,
    resolvedUrl: String?,
    playbackCoordinator: TimelinePlaybackCoordinator,
) {
    var fullScreen by remember(attachmentId) { mutableStateOf(false) }
    val enabled = !resolvedUrl.isNullOrBlank()
    Surface(
        modifier =
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).let { base ->
                if (enabled) base.clickable {
                    playbackCoordinator.activate(attachmentId)
                    fullScreen = true
                } else base
            },
        color = Color.Black,
        shape = MaterialTheme.shapes.large,
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Rounded.Movie,
                contentDescription = null,
                modifier = Modifier.size(42.dp),
                tint = Color.White.copy(alpha = 0.35f),
            )
            Surface(
                color = Color.White.copy(alpha = if (enabled) 0.92f else 0.45f),
                shape = RoundedCornerShape(999.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.media_play_video),
                    modifier = Modifier.padding(10.dp).size(28.dp),
                    tint = Color.Black,
                )
            }
            Text(
                text = attachment.name?.takeIf(String::isNotBlank)
                    ?: stringResource(R.string.media_video),
                modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }

    if (fullScreen && resolvedUrl != null) {
        FullScreenVideoPlayer(
            attachmentId = attachmentId,
            url = resolvedUrl,
            playbackCoordinator = playbackCoordinator,
            onDismiss = {
                fullScreen = false
                playbackCoordinator.clearIfActive(attachmentId)
            },
        )
    }
}

/** 全屏视频播放器使用 Media3 原生控制层，并在 Dialog 关闭或重组移除时立即释放资源。 */
@Composable
private fun FullScreenVideoPlayer(
    attachmentId: String,
    url: String,
    playbackCoordinator: TimelinePlaybackCoordinator,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val player =
        remember(url) {
            ExoPlayer.Builder(context).build().apply {
                setMediaItem(MediaItem.fromUri(url))
                prepare()
                playWhenReady = true
            }
        }

    PausePlayerOnLifecycleStop(player) {
        playbackCoordinator.clearIfActive(attachmentId)
    }

    DisposableEffect(player, attachmentId) {
        onDispose {
            playbackCoordinator.clearIfActive(attachmentId)
            player.release()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { playerContext ->
                    PlayerView(playerContext).apply {
                        useController = true
                        this.player = player
                    }
                },
                update = { view -> view.player = player },
                modifier = Modifier.fillMaxSize(),
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            ) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.close),
                    tint = Color.White,
                )
            }
        }
    }
}

/**
 * 页面进入 STOPPED 时暂停播放器，但不在 ON_START/ON_RESUME 自动继续。
 *
 * 锁屏不会销毁当前 Composition，单靠 onDispose 会让音频/视频在后台继续播放；恢复时保持暂停
 * 则要求用户再次明确点击，避免突然出声。播放器资源仍由各自原有 DisposableEffect 释放。
 */
@Composable
private fun PausePlayerOnLifecycleStop(
    player: Player,
    onStopped: () -> Unit,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentOnStopped by rememberUpdatedState(onStopped)
    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                player.pause()
                currentOnStopped()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/** 普通文件仍沿用系统打开能力；Android 找不到可处理 Activity 时保持当前页面不崩溃。 */
@Composable
private fun FileAttachmentTile(
    attachment: UiMediaAttachment,
    resolvedUrl: String?,
) {
    val context = LocalContext.current
    fun enqueueDownload() {
        when (AttachmentFileActions.enqueueDownload(context, attachment, resolvedUrl)) {
            is AttachmentFileActions.Result.Queued ->
                Toast.makeText(context, R.string.media_file_download_queued, Toast.LENGTH_SHORT).show()
            AttachmentFileActions.Result.Unavailable ->
                Toast.makeText(context, R.string.media_file_unavailable, Toast.LENGTH_SHORT).show()
            AttachmentFileActions.Result.Failed ->
                Toast.makeText(context, R.string.media_file_download_failed, Toast.LENGTH_SHORT).show()
        }
    }
    Surface(
        modifier =
            Modifier.fillMaxWidth().let { base ->
                if (resolvedUrl.isNullOrBlank()) base
                else {
                    base.clickable {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(resolvedUrl)).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                            )
                        }
                    }
                }
            },
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Description,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = attachment.name?.takeIf(String::isNotBlank)
                        ?: stringResource(R.string.media_file),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = attachment.size?.let(::formatAttachmentSize)
                        ?: stringResource(R.string.media_file),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (!resolvedUrl.isNullOrBlank()) {
                IconButton(onClick = ::enqueueDownload) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = stringResource(R.string.media_file_download),
                    )
                }
            }
        }
    }
}

private fun formatAttachmentSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    if (bytes < 1024L * 1024L) return "%.1f KB".format(bytes / 1024f)
    if (bytes < 1024L * 1024L * 1024L) return "%.1f MB".format(bytes / (1024f * 1024f))
    return "%.1f GB".format(bytes / (1024f * 1024f * 1024f))
}

/** URL 缺失时仍显示附件身份，但不提供无效的点击行为。 */
@Composable
private fun UnavailableAttachmentTile(
    attachment: UiMediaAttachment,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = attachment.name?.takeIf(String::isNotBlank)
                    ?: stringResource(R.string.media_audio),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private fun isKnownDuration(durationMs: Long): Boolean = durationMs > 0L && durationMs != C.TIME_UNSET

/** 媒体时间只显示到秒，避免 250ms 的 UI 刷新造成文本持续抖动。 */
internal fun formatMediaTime(durationMs: Long): String {
    val totalSeconds = durationMs.coerceAtLeast(0L) / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

/** 草稿图与时间轴大图共用相同窗口和加载逻辑；已编码的草稿只读取本地 data URL。 */
@Composable
internal fun FullScreenImagePreview(
    resolvedUrl: String,
    name: String?,
    onDismiss: () -> Unit,
    localPreviewUrl: String? = null,
) {
    var viewport by remember { mutableStateOf(Size.Zero) }
    var imageSize by remember { mutableStateOf(Size.Zero) }
    var transform by remember { mutableStateOf(ImagePreviewTransform()) }
    val canZoom = imageSize.width > 0f && imageSize.height > 0f && viewport.width > 0f && viewport.height > 0f
    val zoomLabel = stringResource(R.string.media_image_zoom_in)
    val resetLabel = stringResource(R.string.media_image_zoom_reset)
    LaunchedEffect(viewport, imageSize) {
        transform = transform.constrainedTo(viewport, imageSize)
    }

    fun toggleZoom(centroid: Offset) {
        if (!canZoom) return
        transform = if (transform.scale > 1f) {
            ImagePreviewTransform()
        } else {
            transform.applyGesture(centroid, Offset.Zero, 2f, viewport, imageSize)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            TimelineImageContent(
                resolvedUrl = resolvedUrl,
                name = name,
                localPreviewUrl = localPreviewUrl,
                scale = ContentScale.Fit,
                errorColor = Color.White,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
                    .onSizeChanged { viewport = Size(it.width.toFloat(), it.height.toFloat()) }
                    .clipToBounds()
                    // 手势作用于固定视口，避免缩放后的图层反过来改变指针坐标或覆盖关闭按钮。
                    // 后续读取最新尺寸。签名图替换本地图时可以修正边界，无需中断正在进行的手势。
                    .pointerInput(canZoom) {
                        if (canZoom) {
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                transform = transform.applyGesture(centroid, pan, zoom, viewport, imageSize)
                            }
                        }
                    }
                    .pointerInput(canZoom) {
                        if (canZoom) detectTapGestures(onDoubleTap = ::toggleZoom)
                    }
                    .semantics {
                        if (canZoom) {
                            customActions = listOf(
                                CustomAccessibilityAction(if (transform.scale > 1f) resetLabel else zoomLabel) {
                                    toggleZoom(Offset(viewport.width / 2f, viewport.height / 2f))
                                    true
                                },
                            )
                        }
                    },
                imageModifier = Modifier.graphicsLayer {
                    scaleX = transform.scale
                    scaleY = transform.scale
                    translationX = transform.offset.x
                    translationY = transform.offset.y
                },
                decodeEdge = FULL_SCREEN_IMAGE_DECODE_EDGE,
                onImageSize = { size -> imageSize = size },
            )
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                // 放大后的亮色图片可能延伸到按钮下方，保留可读的对比度。
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = Color.Black.copy(alpha = 0.65f),
                    contentColor = Color.White,
                ),
            ) {
                Icon(
                    Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.close),
                )
            }
        }
    }
}
