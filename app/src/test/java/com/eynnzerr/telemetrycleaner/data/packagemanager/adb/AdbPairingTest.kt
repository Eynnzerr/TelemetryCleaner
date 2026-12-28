package com.eynnzerr.telemetrycleaner.data.packagemanager.adb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbPairingTest {
    @Test
    fun pairingCodeKeepsOnlyDigitsUpToSix() {
        assertEquals("123456", normalizeAdbPairingCode("12 34-56"))
        assertEquals("123456", normalizeAdbPairingCode("12345678"))
        assertEquals("", normalizeAdbPairingCode("no digits"))
        assertEquals("", normalizeAdbPairingCode(""))
    }

    @Test
    fun rejectedOrExpiredCodeMessagesAreRetryableInPlace() {
        assertTrue(isInvalidPairingCodeMessage("配对失败：配对码错误或已过期"))
        assertTrue(isInvalidPairingCodeMessage("SPAKE2 失败（配对码可能已过期或错误）：bad record mac"))
        assertFalse(isInvalidPairingCodeMessage("TLS 握手失败（请确认已开启「使用配对码配对设备」页面）：timeout"))
        assertFalse(isInvalidPairingCodeMessage("配对超时：未收到对端消息"))
        assertFalse(isInvalidPairingCodeMessage("配对失败：设备返回异常响应"))
        assertFalse(isInvalidPairingCodeMessage(null))
        assertFalse(isInvalidPairingCodeMessage(""))
    }
}