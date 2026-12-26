package com.flipafk.hub.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit test kiểm chứng máy trạng thái giọng nói [AlilyVoiceStateMachine] của Alily AI:
 * - Đúng 1 vòng đời: IDLE_WAITING -> LISTENING -> PROCESSING -> SPEAKING -> IDLE_WAITING.
 * - Chặn tuyệt đối lỗi Samsung bắn `onResults` 2 lần cho cùng 1 phiên nghe.
 * - Chặn `onPartialResults` gửi lên Gemini.
 * - Chặn callback trễ (`onResults`/`onError`) từ phiên nghe cũ.
 * - Chặn đọc lặp TTS 2 lần cho cùng 1 `replyNonce` (Cover + Main + DeX / Recomposition).
 * - Đọc xong luôn dừng hẳn ở `IDLE_WAITING`, KHÔNG tự mở lại micro.
 */
class AlilyVoiceStateMachineTest {

    @Test
    fun fullVoiceLifecycle_stopsStrictlyAtIdleWaiting() {
        val sm = AlilyVoiceStateMachine()
        assertEquals(VoiceSessionState.IDLE_WAITING, sm.state.value.sessionState)

        // 1. Bắt đầu nghe
        val (sessionId, delivered) = sm.beginListening()
        assertEquals(VoiceSessionState.LISTENING, sm.state.value.sessionState)
        assertEquals(sessionId, sm.state.value.activeListenSessionId)

        // 2. Partial results chỉ cập nhật chữ tạm trên UI, không đổi sang PROCESSING
        sm.onPartialResult(sessionId, "Thời tiết hôm")
        assertEquals(VoiceSessionState.LISTENING, sm.state.value.sessionState)
        assertEquals("Thời tiết hôm", sm.state.value.liveCaption)

        // 3. Final result chốt câu hỏi duy nhất 1 lần -> chuyển sang PROCESSING
        val accepted = sm.onFinalResult(sessionId, delivered, "Thời tiết hôm nay thế nào?")
        assertEquals("Thời tiết hôm nay thế nào?", accepted)
        assertEquals(VoiceSessionState.PROCESSING, sm.state.value.sessionState)
        assertNull(sm.state.value.activeListenSessionId)

        // 4. Nhận replyNonce mới -> đọc TTS duy nhất 1 lần
        assertTrue(sm.tryClaimReplyNonce(1L))
        val reply = sm.openReply(messageId = "msg-1")
        val utteranceId = sm.addReplyPart(reply, "Trời nắng.")
        sm.closeReply(reply)
        assertEquals(VoiceSessionState.SPEAKING, sm.state.value.sessionState)
        assertEquals("msg-1", sm.state.value.speakingMessageId)

        // 5. TTS đọc xong -> dừng hoàn toàn ở IDLE_WAITING (KHÔNG tự quay lại LISTENING)
        sm.onTtsStart(utteranceId)
        assertEquals(VoiceSessionState.SPEAKING, sm.state.value.sessionState)
        sm.onTtsFinished(utteranceId)
        assertEquals(VoiceSessionState.IDLE_WAITING, sm.state.value.sessionState)
        assertNull(sm.state.value.speakingMessageId)
        assertNull(sm.state.value.activeListenSessionId)
    }

    @Test
    fun nextUtterance_isReportedUntilTheEngineStartsAndFinishesIt() {
        val sm = AlilyVoiceStateMachine()
        val reply = sm.openReply(messageId = "msg-1")
        val first = sm.addReplyPart(reply, "Câu một.")!!
        val second = sm.addReplyPart(reply, "Câu hai.")!!
        assertEquals(first, sm.nextUtterance())
        assertFalse(sm.isStarted(first))
        sm.onTtsStart(first)
        assertTrue(sm.isStarted(first))
        sm.onTtsFinished(first)
        assertEquals(second, sm.nextUtterance())
        assertFalse(sm.isStarted(second))
    }

    @Test
    fun samsungDoubleOnResults_isBlockedByAtomicFlag() {
        val sm = AlilyVoiceStateMachine()
        val (sessionId, delivered) = sm.beginListening()

        val first = sm.onFinalResult(sessionId, delivered, "Bật đèn pin giúp tôi")
        val second = sm.onFinalResult(sessionId, delivered, "Bật đèn pin giúp tôi")

        assertEquals("Bật đèn pin giúp tôi", first)
        assertNull(second)
        assertEquals(VoiceSessionState.PROCESSING, sm.state.value.sessionState)
    }

    @Test
    fun staleSessionCallbacks_areIgnored() {
        val sm = AlilyVoiceStateMachine()
        val (oldSession, oldFlag) = sm.beginListening()
        val (newSession, newFlag) = sm.beginListening()

        // Callback từ phiên cũ phải bị bỏ qua hoàn toàn
        assertNull(sm.onFinalResult(oldSession, oldFlag, "Câu hỏi cũ bị lặp"))
        sm.onRecognitionError(oldSession, oldFlag)
        assertEquals(VoiceSessionState.LISTENING, sm.state.value.sessionState)
        assertEquals(newSession, sm.state.value.activeListenSessionId)

        // Phiên mới vẫn hoạt động chuẩn
        assertEquals("Câu hỏi mới", sm.onFinalResult(newSession, newFlag, "Câu hỏi mới"))
        assertEquals(VoiceSessionState.PROCESSING, sm.state.value.sessionState)
    }

    @Test
    fun errorAfterDeliveredResult_doesNotResetProcessingState() {
        val sm = AlilyVoiceStateMachine()
        val (sessionId, delivered) = sm.beginListening()

        assertEquals("Mấy giờ rồi", sm.onFinalResult(sessionId, delivered, "Mấy giờ rồi"))
        assertEquals(VoiceSessionState.PROCESSING, sm.state.value.sessionState)

        // Samsung hay bắn ERROR_CLIENT / ERROR_NO_MATCH ngay sau onResults -> phải bỏ qua
        sm.onRecognitionError(sessionId, delivered)
        assertEquals(VoiceSessionState.PROCESSING, sm.state.value.sessionState)
    }

    @Test
    fun duplicateReplyNonce_neverSpeaksTwice() {
        val sm = AlilyVoiceStateMachine()

        // Mô phỏng Cover OS + MainActivity + DeX cùng nhận sự kiện trả lời nonce = 5
        assertTrue(sm.tryClaimReplyNonce(5L))
        assertFalse(sm.tryClaimReplyNonce(5L))
        assertFalse(sm.tryClaimReplyNonce(4L))
        assertFalse(sm.tryClaimReplyNonce(0L))

        // Chỉ nonce lớn hơn tiếp theo mới được phép đọc
        assertTrue(sm.tryClaimReplyNonce(6L))
        assertFalse(sm.tryClaimReplyNonce(6L))
    }

    @Test
    fun staleTtsDoneCallback_doesNotInterruptNewSpeechOrListening() {
        val sm = AlilyVoiceStateMachine()
        val oldUtt = sm.addReplyPart(sm.openReply("msg-old"), "Câu cũ.")
        val (listenId, _) = sm.beginListening()
        assertEquals(VoiceSessionState.LISTENING, sm.state.value.sessionState)

        // Callback onDone trễ của TTS cũ không được phép kéo LISTENING về IDLE_WAITING
        sm.onTtsFinished(oldUtt)
        assertEquals(VoiceSessionState.LISTENING, sm.state.value.sessionState)
        assertEquals(listenId, sm.state.value.activeListenSessionId)
    }

    @Test
    fun streamedReply_staysSpeakingUntilLastSentence() {
        val sm = AlilyVoiceStateMachine()
        sm.markProcessingFromText()
        val reply = sm.openReply("msg-1")
        assertEquals(VoiceSessionState.PROCESSING, sm.state.value.sessionState)

        val first = sm.addReplyPart(reply, "Câu một.")
        sm.onTtsStart(first)
        assertEquals("Câu một.", sm.state.value.liveCaption)
        assertTrue(sm.state.value.isVoicing)

        // Đọc hết hàng nhưng máy chủ còn đang viết: chờ câu kế tiếp, môi ngừng cử động.
        sm.onTtsFinished(first)
        assertEquals(VoiceSessionState.SPEAKING, sm.state.value.sessionState)
        assertFalse(sm.state.value.isVoicing)

        val second = sm.addReplyPart(reply, "Câu hai.")
        sm.closeReply(reply)
        assertEquals(VoiceSessionState.SPEAKING, sm.state.value.sessionState)
        sm.onTtsFinished(second)
        assertEquals(VoiceSessionState.IDLE_WAITING, sm.state.value.sessionState)
    }

    @Test
    fun interruptedReply_dropsSentencesThatArriveLater() {
        val sm = AlilyVoiceStateMachine()
        val reply = sm.openReply("msg-1")
        sm.addReplyPart(reply, "Câu một.")
        val (sessionId, _) = sm.beginListening()

        assertNull(sm.addReplyPart(reply, "Câu tới trễ."))
        sm.closeReply(reply)
        assertEquals(VoiceSessionState.LISTENING, sm.state.value.sessionState)
        assertEquals(sessionId, sm.state.value.activeListenSessionId)
    }
}
