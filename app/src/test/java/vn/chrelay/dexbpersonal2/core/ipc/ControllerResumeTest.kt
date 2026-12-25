package vn.chrelay.dexbpersonal2.core.ipc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerResumeTest {

    private val secret = "0123456789abcdef0123456789abcdef"
    private val token = "fedcba9876543210fedcba9876543210"
    private val apk = "/data/app/~~Ab-c_1==/com.flipafk.hub-Xy==/base.apk"

    @Test
    fun requestSurvivesTheRoundTrip() {
        val request = ResumeRequest(secret, token, apk)
        assertEquals(request, ResumeRequest.decode(request.encode()))
    }

    @Test
    fun malformedRequestsAreRejected() {
        assertNull(ResumeRequest.decode(null))
        assertNull(ResumeRequest.decode("$secret $token"))
        assertNull(ResumeRequest.decode("$secret $token /data/app/x.apk'; reboot; '"))
        assertNull(ResumeRequest.decode("abc $token $apk"))
    }

    @Test
    fun onlyTheHolderOfTheSecretCanReattach() {
        val received = mutableListOf<ResumeRequest>()
        val server = ControllerResumeServer(secret) { received += it; true }
        server.start()
        try {
            assertFalse(ControllerResumeServer.request(server.port, ResumeRequest(token, token, apk)))
            assertTrue(received.isEmpty())
            assertTrue(ControllerResumeServer.request(server.port, ResumeRequest(secret, token, apk)))
            // Lần mở app sau vẫn nối lại được với cùng bộ điều khiển.
            assertTrue(ControllerResumeServer.request(server.port, ResumeRequest(secret, token, apk)))
            assertEquals(2, received.size)
        } finally {
            server.close()
        }
        assertFalse(ControllerResumeServer.request(server.port, ResumeRequest(secret, token, apk)))
    }
}
