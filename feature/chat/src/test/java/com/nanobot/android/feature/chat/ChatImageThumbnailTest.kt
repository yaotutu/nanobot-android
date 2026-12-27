package com.nanobot.android.feature.chat

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.nanobot.android.feature.chat.media.chatThumbnailSize
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatImageThumbnailTest {
    @Test
    fun `large landscape and small portrait fit the same limits`() {
        // 横图先触及宽度上限，像素很少的竖图同样可以放大至高度上限。
        assertEquals(DpSize(320.dp, 180.dp), chatThumbnailSize(720.dp, Size(3200f, 1800f)))
        assertEquals(DpSize(100.dp, 200.dp), chatThumbnailSize(720.dp, Size(10f, 20f)))
    }

    @Test
    fun `column width limits both the image and its placeholder`() {
        // 双列和窄屏传入的是实际可用宽度，不能被全屏宽度或原图像素覆盖。
        assertEquals(DpSize(160.dp, 80.dp), chatThumbnailSize(160.dp, Size(800f, 400f)))
        assertEquals(DpSize(160.dp, 100.dp), chatThumbnailSize(160.dp, Size.Zero))
    }

    @Test
    fun `extreme aspect ratios retain a tap target within the available width`() {
        // 此处验证相框的点击尺寸，绘制层仍在相框里以 Fit 显示完整画面。
        assertEquals(DpSize(48.dp, 200.dp), chatThumbnailSize(320.dp, Size(8f, 800f)))
        assertEquals(DpSize(320.dp, 48.dp), chatThumbnailSize(320.dp, Size(800f, 8f)))
        assertEquals(DpSize(32.dp, 48.dp), chatThumbnailSize(32.dp, Size(800f, 8f)))
    }
}
