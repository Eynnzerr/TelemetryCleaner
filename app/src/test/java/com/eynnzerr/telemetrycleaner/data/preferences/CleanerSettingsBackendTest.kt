package com.eynnzerr.telemetrycleaner.data.preferences

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.eynnzerr.telemetrycleaner.data.PrivilegeBackend
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanerSettingsBackendTest {
    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())

        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val updated = transform(state.value)
            state.value = updated
            return updated
        }
    }

    @Test
    fun adbSelectionIsReadableFromAndroid11Only() = runTest {
        val store = InMemoryPreferencesDataStore()
        val android11 = CleanerSettings(store, logWarning = { _, _ -> }, sdkInt = 30)
        assertTrue(android11.setPrivilegeBackend(PrivilegeBackend.ADB))
        assertEquals(PrivilegeBackend.ADB, android11.readSavedPrivilegeBackend())

        // A settings backup restored on Android 9/10 must not enable the unsupported backend.
        val android10 = CleanerSettings(store, logWarning = { _, _ -> }, sdkInt = 29)
        val android9 = CleanerSettings(store, logWarning = { _, _ -> }, sdkInt = 28)
        assertNull(android10.readSavedPrivilegeBackend())
        assertNull(android9.readSavedPrivilegeBackend())
    }

    @Test
    fun inheritedBackendsRemainReadableBelowAndroid11() = runTest {
        val store = InMemoryPreferencesDataStore()
        val android10 = CleanerSettings(store, logWarning = { _, _ -> }, sdkInt = 29)
        assertTrue(android10.setPrivilegeBackend(PrivilegeBackend.SHIZUKU))
        assertEquals(PrivilegeBackend.SHIZUKU, android10.readSavedPrivilegeBackend())
        assertTrue(android10.setPrivilegeBackend(PrivilegeBackend.ROOT))
        assertEquals(PrivilegeBackend.ROOT, android10.readSavedPrivilegeBackend())
    }
}