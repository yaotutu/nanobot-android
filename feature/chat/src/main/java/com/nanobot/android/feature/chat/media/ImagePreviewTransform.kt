package com.nanobot.android.feature.chat.media

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size

/** 大图以适配窗口的尺寸作为 1 倍。缩放和平移以当前视口为坐标系。 */
internal data class ImagePreviewTransform(
    val scale: Float = 1f,
    val offset: Offset = Offset.Zero,
) {
    fun applyGesture(
        centroid: Offset,
        pan: Offset,
        zoom: Float,
        viewport: Size,
        image: Size,
    ): ImagePreviewTransform {
        val nextScale = (scale * zoom).coerceIn(1f, 4f)
        val center = Offset(viewport.width / 2f, viewport.height / 2f)
        val pivot = centroid - center
        // 缩放围绕手指中心发生，尽量保持手指所指的图片细节留在原位，再叠加拖动。
        val nextOffset = (offset - pivot) * (nextScale / scale) + pivot + pan
        return ImagePreviewTransform(nextScale, nextOffset).constrainedTo(viewport, image)
    }

    fun constrainedTo(viewport: Size, image: Size): ImagePreviewTransform {
        // 回到适配大小时清掉两轴偏移，也避免浮点误差在 1 倍时留下可拖动的边缘。
        if (scale == 1f || viewport.width <= 0f || viewport.height <= 0f || image.width <= 0f || image.height <= 0f) {
            return ImagePreviewTransform()
        }
        // 边界按适配后实际画面的尺寸计算。放大后该轴仍小于视口时保持居中，避免拖出整块空白。
        val fit = minOf(viewport.width / image.width, viewport.height / image.height)
        val limitX = ((image.width * fit * scale - viewport.width) / 2f).coerceAtLeast(0f)
        val limitY = ((image.height * fit * scale - viewport.height) / 2f).coerceAtLeast(0f)
        return copy(offset = Offset(offset.x.coerceIn(-limitX, limitX), offset.y.coerceIn(-limitY, limitY)))
    }
}
