package com.nanobot.android.standby

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StandbyVoiceWaveformTest {
    @Test
    fun silenceFlattensHaloAndLouderSlicesGrowLocally() {
        // 验证亮起位置来自真实采样区段，低于噪声线的静态底噪不产生视觉起伏。
        val quiet = voiceWaveform(120, .01f, .2f) { .005f }
        assertTrue(quiet.all { it == 0f })
        val voice = voiceWaveform(120, .01f, .2f) { index ->
            when (index) {
                in 30..39 -> -.9f
                in 70..79 -> .06f
                else -> 0f
            }
        }
        assertEquals(1f, voice[3], 0f)
        assertEquals(.5f, voice[7], .0001f)
        assertEquals(2, voice.count { it > 0f })
    }
}
