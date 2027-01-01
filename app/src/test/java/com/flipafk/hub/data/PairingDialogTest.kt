package com.flipafk.hub.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.ConnectException

class PairingDialogTest {

    @Test
    fun `doc ma va cong trong hop ma, bo qua cong cua trang phia sau`() {
        val texts = listOf(
            "Địa chỉ IP và cổng", "192.168.1.9:37099",
            "Ghép nối với thiết bị", "Mã ghép nối Wi-Fi", "482 913", "Địa chỉ IP và cổng", "192.168.1.9:44207", "Hủy"
        )
        assertEquals(PairingDialog("482913", 44207), PairingDialogText.parse(texts))
    }

    @Test
    fun `hop ma chua ghi cong thi van lay duoc ma`() {
        assertEquals(PairingDialog("482913", 0), PairingDialogText.parse(listOf("192.168.1.9:37099", "482913")))
    }

    @Test
    fun `dia chi IPv6 van doc duoc cong`() {
        assertEquals(PairingDialog("111222", 40001), PairingDialogText.parse(listOf("111222", "[fe80::1%wlan0]:40001")))
    }

    @Test
    fun `trang khong co ma thi khong doan bua`() {
        assertNull(PairingDialogText.parse(listOf("Gỡ lỗi không dây", "192.168.1.9:37099", "Phiên bản 16", "1234567")))
    }

    @Test
    fun `go ma theo nhieu cach`() {
        assertEquals(PairingDialog("123456", 0), PairingDialogText.parseTyped("123456"))
        assertEquals(PairingDialog("123456", 0), PairingDialogText.parseTyped("123 456"))
        assertEquals(PairingDialog("123456", 41235), PairingDialogText.parseTyped("41235 123456"))
        assertEquals(PairingDialog("123456", 41235), PairingDialogText.parseTyped("41235123456"))
        assertNull(PairingDialogText.parseTyped("12345"))
        assertNull(PairingDialogText.parseTyped(""))
    }

    @Test
    fun `loi trong nhat ky duoc hieu dung nguyen nhan`() {
        val closed = ConnectException("failed to connect to /127.0.0.1 (port 44207): connect failed: ECONNREFUSED (Connection refused)")
        assertEquals(PairingFailure.DIALOG_CLOSED, PairingFailure.of(closed))
        assertEquals(PairingFailure.WRONG_CODE, PairingFailure.of(Exception("x", java.io.IOException("Could not exchange peer info."))))
        assertEquals(PairingFailure.NO_ANSWER, PairingFailure.of(java.net.SocketTimeoutException("connect timed out")))
        assertEquals(
            PairingFailure.SIGNING,
            PairingFailure.of(Exception("Read error: Failure in SSL library, usually a protocol error error:04000044:RSA routines:OPENSSL_internal:internal error"))
        )
        assertEquals(PairingFailure.OTHER, PairingFailure.of(IllegalStateException("khác")))
    }
}
