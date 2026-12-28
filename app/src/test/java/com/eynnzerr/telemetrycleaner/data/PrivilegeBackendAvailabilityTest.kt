package com.eynnzerr.telemetrycleaner.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivilegeBackendAvailabilityTest {
    @Test
    fun adbWirelessBackendExistsOnlyFromAndroid11() {
        assertFalse(isAdbWirelessSupported(28))
        assertFalse(isAdbWirelessSupported(29))
        assertTrue(isAdbWirelessSupported(30))
        assertTrue(isAdbWirelessSupported(37))
    }

    @Test
    fun backendChoicesHideLocalAdbBelowAndroid11() {
        assertEquals(
            listOf(PrivilegeBackend.SHIZUKU, PrivilegeBackend.ROOT),
            privilegeBackendChoices(28),
        )
        assertEquals(
            listOf(PrivilegeBackend.SHIZUKU, PrivilegeBackend.ROOT),
            privilegeBackendChoices(29),
        )
        assertEquals(
            listOf(PrivilegeBackend.ADB, PrivilegeBackend.SHIZUKU, PrivilegeBackend.ROOT),
            privilegeBackendChoices(30),
        )
        assertEquals(
            listOf(PrivilegeBackend.ADB, PrivilegeBackend.SHIZUKU, PrivilegeBackend.ROOT),
            privilegeBackendChoices(37),
        )
    }

    @Test
    fun savedLocalAdbChoiceIsIgnoredBelowAndroid11() {
        assertNull(availablePrivilegeBackend(PrivilegeBackend.ADB, 28))
        assertNull(availablePrivilegeBackend(PrivilegeBackend.ADB, 29))
        assertEquals(PrivilegeBackend.ADB, availablePrivilegeBackend(PrivilegeBackend.ADB, 30))
        assertEquals(PrivilegeBackend.SHIZUKU, availablePrivilegeBackend(PrivilegeBackend.SHIZUKU, 28))
        assertEquals(PrivilegeBackend.ROOT, availablePrivilegeBackend(PrivilegeBackend.ROOT, 28))
    }
}