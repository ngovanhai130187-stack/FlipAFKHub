package com.flipafk.hub.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VietnameseVoiceTest {
    @Test
    fun `nhận ra giọng nam nữ theo mã giọng của Google và Samsung`() {
        listOf("vi-vn-x-vic-local", "vi-VN-x-vif-network", "vi-VN-SMTf00", "vietnamese female").forEach {
            assertEquals(it, VoiceGender.FEMALE, VietnameseVoice.genderOf(it))
        }
        listOf("vi-vn-x-vie-local", "vi-vn-x-gft-network", "vi-VN-SMTm00", "vietnamese male").forEach {
            assertEquals(it, VoiceGender.MALE, VietnameseVoice.genderOf(it))
        }
        assertEquals(VoiceGender.UNKNOWN, VietnameseVoice.genderOf("vi-VN-language"))
    }
}
