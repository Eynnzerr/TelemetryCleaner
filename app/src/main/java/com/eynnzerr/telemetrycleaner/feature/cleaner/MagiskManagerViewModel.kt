package com.eynnzerr.telemetrycleaner.feature.cleaner

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.eynnzerr.telemetrycleaner.data.CleanerRepository
import com.eynnzerr.telemetrycleaner.data.MagiskModuleEntry
import com.eynnzerr.telemetrycleaner.data.packagemanager.MagiskOverlayWriter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Screen state for the Magisk overlay module manager. */
data class MagiskManagerState(
    val modules: List<MagiskModuleEntry> = emptyList(),
    val loading: Boolean = false,
    val removingId: String? = null,
)

/** Owns module listing and removal for the manager screen. */
internal class MagiskManagerViewModel(
    private val repository: CleanerRepository,
) : ViewModel() {
    private val mutableState = MutableStateFlow(MagiskManagerState())
    val state: StateFlow<MagiskManagerState> = mutableState.asStateFlow()

    /** Module disable-state snapshot taken on entering the screen. */
    private var entryDisabled = emptyMap<String, Boolean>()

    init {
        refresh()
    }

    /** Captures the current module switch states as the baseline for this visit. */
    suspend fun snapshotOnEnter() {
        entryDisabled = repository.listMagiskModules().associate { it.moduleId to it.disabled }
    }

    /**
     * Compares current module switch states with the entry snapshot and consumes it.
     * Returns true if any module's disabled state changed during this visit.
     */
    suspend fun consumeStateChanged(): Boolean {
        val current = repository.listMagiskModules().associate { it.moduleId to it.disabled }
        val changed = current != entryDisabled
        entryDisabled = emptyMap()
        return changed
    }

    /** Reads the real module list from the filesystem. */
    fun refresh() {
        viewModelScope.launch {
            mutableState.value = mutableState.value.copy(loading = true)
            val modules = repository.listMagiskModules()
            mutableState.value = MagiskManagerState(modules = modules, loading = false)
        }
    }

    /** Cancels a mount (writes disable flag) and refreshes the list. */
    fun cancelMount(moduleId: String) {
        viewModelScope.launch {
            mutableState.value = mutableState.value.copy(removingId = moduleId)
            repository.cancelMagiskMount(moduleId)
            mutableState.value = MagiskManagerState(modules = repository.listMagiskModules())
        }
    }

    /** Re-enables a cancelled mount and refreshes the list. */
    fun remount(moduleId: String) {
        viewModelScope.launch {
            mutableState.value = mutableState.value.copy(removingId = moduleId)
            repository.remountMagisk(moduleId)
            mutableState.value = MagiskManagerState(modules = repository.listMagiskModules())
        }
    }

    /** Re-enables a cancelled mount by package name, for the main-list Remount button. */
    fun remountPackage(packageName: String) {
        remount(MagiskOverlayWriter.moduleId(packageName))
    }

    /** Removes one module and refreshes the list. */
    fun remove(moduleId: String) {
        viewModelScope.launch {
            mutableState.value = mutableState.value.copy(removingId = moduleId)
            repository.removeMagiskModule(moduleId)
            val modules = repository.listMagiskModules()
            mutableState.value = MagiskManagerState(modules = modules)
        }
    }
}
