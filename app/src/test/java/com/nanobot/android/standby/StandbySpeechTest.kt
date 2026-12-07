package com.nanobot.android.standby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StandbySpeechTest {
    @Test
    fun readsPastEngineLimitAndPrefersSentenceBoundary() {
        val text = "这是第一句。这是第二句。最后一句。"
        val chunks = standbySpeechChunks(text, 9).toList()

        // 长回复继续播报后续片段，中文句号留在自己的句子里。
        assertEquals(listOf("这是第一句。", "这是第二句。", "最后一句。"), chunks)
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun doesNotSplitSurrogatePairsAtHardLimit() {
        val text = "abc😀def"
        val chunks = standbySpeechChunks(text, 4).toList()

        // 硬截断也要完整保留 UTF-16 代理对，避免给语音引擎传入残缺字符。
        assertEquals(listOf("abc", "😀de", "f"), chunks)
        assertTrue(chunks.all { it.length <= 4 })
        assertEquals(text, chunks.joinToString(""))
    }
}
