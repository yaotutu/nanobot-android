package com.nanobot.android.feature.chat.media

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp

private val ThumbnailMaxWidth = 320.dp
private val ThumbnailMaxHeight = 200.dp
private val ThumbnailMinTouchSize = 48.dp

/** 正文图片和附件共用同一套聊天缩略图边界，父级仍可用气泡或网格列宽进一步约束。 */
@Composable
internal fun ChatImageThumbnail(
    imageKey: String,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable (decodeEdge: Int, onImageSize: (Size) -> Unit) -> Unit,
) {
    var imageSize by remember(imageKey) { mutableStateOf(Size.Zero) }
    BoxWithConstraints(modifier.widthIn(max = ThumbnailMaxWidth)) {
        val frame = chatThumbnailSize(maxWidth, imageSize)
        // 解码上限只跟列宽和高度上限有关，首帧读到宽高并收紧相框后不会用新尺寸重新加载。
        val decodeEdge = with(LocalDensity.current) { maxOf(maxWidth, ThumbnailMaxHeight).roundToPx() }
        Surface(
            onClick = onOpen,
            modifier = Modifier.size(frame.width, frame.height),
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            enabled = enabled,
        ) {
            content(decodeEdge) { imageSize = it }
        }
    }
}

internal fun chatThumbnailSize(maxWidth: Dp, imageSize: Size): DpSize {
    val widthLimit = minOf(maxWidth, ThumbnailMaxWidth)
    // 加载中先预留紧凑的横图空间；拿到实际宽高后，按先触及的边界等比缩放，小图也使用同一规则。
    val ratio = if (imageSize.width > 0f && imageSize.height > 0f) {
        imageSize.width / imageSize.height
    } else {
        ThumbnailMaxWidth / ThumbnailMaxHeight
    }
    val width = minOf(widthLimit, ThumbnailMaxHeight * ratio)
    val height = minOf(ThumbnailMaxHeight, widthLimit / ratio)
    // 极细长图依然完整绘制，额外空间只扩大点击区域；窄列下点击区域也不能超出父级。
    return DpSize(
        maxOf(width, minOf(ThumbnailMinTouchSize, widthLimit)),
        maxOf(height, ThumbnailMinTouchSize),
    )
}
