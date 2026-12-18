package com.nanobot.android.feature.chat

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import com.nanobot.android.feature.chat.media.ImagePreviewTransform
import org.junit.Assert.assertEquals
import org.junit.Test

class ImagePreviewTransformTest {
    private val viewport = Size(800f, 600f)
    private val center = Offset(400f, 300f)

    @Test
    fun `zoom keeps the detail under an off center tap in place`() {
        // 点击中心左上方时，放大后须补偿缩放带来的位移，才能继续看同一处细节。
        val next = ImagePreviewTransform().applyGesture(
            centroid = Offset(300f, 250f),
            pan = Offset.Zero,
            zoom = 2f,
            viewport = viewport,
            image = viewport,
        )
        assertEquals(ImagePreviewTransform(2f, Offset(100f, 50f)), next)
    }

    @Test
    fun `dragging uses fitted image dimensions on each axis`() {
        // 宽图放大两倍后，高度仍小于视口。横轴能拖到边缘，纵轴始终居中。
        val next = ImagePreviewTransform(2f).applyGesture(
            centroid = center,
            pan = Offset(700f, -700f),
            zoom = 1f,
            viewport = viewport,
            image = Size(400f, 100f),
        )
        assertEquals(2f, next.scale, 0f)
        assertEquals(400f, next.offset.x, 0f)
        assertEquals(0f, next.offset.y, 0f)
    }

    @Test
    fun `pinch clamps zoom and clears pan at fitted size`() {
        // 到达上限后继续捏合放大不会推走画面，缩回适配大小时两轴偏移同时归零。
        val zoomed = ImagePreviewTransform(3f).applyGesture(
            centroid = center,
            pan = Offset(200f, -100f),
            zoom = 3f,
            viewport = viewport,
            image = viewport,
        )
        assertEquals(ImagePreviewTransform(4f, Offset(200f, -100f)), zoomed)
        val fitted = zoomed.applyGesture(center, Offset.Zero, 0.1f, viewport, viewport)
        assertEquals(ImagePreviewTransform(), fitted)
    }
}
