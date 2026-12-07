package com.nanobot.android.standby

import org.junit.Assert.assertEquals
import org.junit.Test

class StandbyUtteranceEndTest {
    @Test
    fun waitsForSpeechAndNeverSubmitsAnEmptyRecording() {
        // 唤醒后没有说话时，普通停顿阈值不应结束对话并发送。
        assertEquals(StandbyLiveRecorder.EndState.Continue, standbyUtteranceEnd(2_200L, 1_000L, 0L))
        assertEquals(StandbyLiveRecorder.EndState.Empty, standbyUtteranceEnd(9_000L, 1_000L, 0L))
    }

    @Test
    fun submitsOnlyAfterContinuousSilenceFollowingSpeech() {
        // 新的发声刷新计时，短句中间的停顿不会提交。
        assertEquals(StandbyLiveRecorder.EndState.Continue, standbyUtteranceEnd(3_099L, 1_000L, 2_000L))
        assertEquals(StandbyLiveRecorder.EndState.Silence, standbyUtteranceEnd(3_100L, 1_000L, 2_000L))
        assertEquals(StandbyLiveRecorder.EndState.Continue, standbyUtteranceEnd(3_100L, 1_000L, 2_700L))
    }
}
