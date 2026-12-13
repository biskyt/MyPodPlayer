package com.biskyt.mypodplayer.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechModelTest {
    @Test
    fun theSnapdragon8Gen3UsesTheNpuModel() {
        assertEquals(SpeechModel.QUALCOMM_TINY, SpeechModel.forPhone("SM8650", npuFailed = false))
    }

    @Test
    fun otherPhonesUseTheCpuModel() {
        assertEquals(SpeechModel.WHISPER_TINY_EN, SpeechModel.forPhone("SM8750", npuFailed = false))
        assertEquals(SpeechModel.WHISPER_TINY_EN, SpeechModel.forPhone(null, npuFailed = false))
    }

    @Test
    fun afterTheNpuFailedTheCpuModel() {
        assertEquals(SpeechModel.WHISPER_TINY_EN, SpeechModel.forPhone("SM8650", npuFailed = true))
    }
}
