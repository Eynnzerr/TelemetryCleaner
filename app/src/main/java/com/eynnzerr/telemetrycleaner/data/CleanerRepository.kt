package com.eynnzerr.telemetrycleaner.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import androidx.annotation.MainThread
import com.eynnzerr.telemetrycleaner.BuildConfig
import com.eynnzerr.telemetrycleaner.data.packagemanager.DhizukuBridge
import com.eynnzerr.telemetrycleaner.data.packagemanager.MagiskOverlayWriter
import com.eynnzerr.telemetrycleaner.data.packagemanager.OverlayTargetResolution
import com.eynnzerr.telemetrycleaner.data.packagemanager.PackageCommands
import com.eynnzerr.telemetrycleaner.data.packagemanager.PackageShellResult
import com.eynnzerr.telemetrycleaner.data.packagemanager.PackageFallback
import com.eynnzerr.telemetrycleaner.data.packagemanager.PackageFallbackResult
import com.eynnzerr.telemetrycleaner.data.packagemanager.PackageLookupResult
import com.eynnzerr.telemetrycleaner.data.packagemanager.PrivilegeSessionManager
import com.eynnzerr.telemetrycleaner.data.packagemanager.toLookupResult
import com.eynnzerr.telemetrycleaner.data.preferences.AutoCleanupHistoryStore
import com.eynnzerr.telemetrycleaner.data.preferences.AutoCleanupRemoval
import com.eynnzerr.telemetrycleaner.data.preferences.CleanerSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Results of one background check against a fresh package-manager snapshot.
 *
 * @property hasSpaces Whether any opted-in spaces were available.
 * @property outcomes Results of the attempted removals.
 * @property hasUnverifiedPackages Whether some observed states could not be confirmed.
 */
internal data class AutoCleanupResult(
    val hasSpaces: Boolean,
    val outcomes: List<ChangeOutcome>,
    val hasUnverifiedPackages: Boolean = false,
)

/** Signals a persisted change to the user's custom package directory. */
internal sealed interface CustomPackageChange {
    data class Added(val packageName: String) : CustomPackageChange
    data class Removed(val packageName: String) : CustomPackageChange
}

/**
 * Persists a custom-directory membership edit under [mutex] so waiting for the lock remains
 * cancellable, while the write and change-event emission complete atomically once acquired.
 */
internal suspend fun commitCustomPackageChange(
    mutex: Mutex,
    packageName: String,
    included: Boolean,
    persist: suspend (String, Boolean) -> Boolean,
    emitChange: suspend (CustomPackageChange) -> Unit,
): Boolean {
    val blocked = included && (packageName in PackageDirectory.variants || packageName in CriticalSystemPackages.names)
    if (blocked || packageName in PackageDirectory.variants) return false
    return mutex.withLock {
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            val saved = persist(packageName, included)
            if (saved) {
                val change = if (included) {
                    CustomPackageChange.Added(packageName)
                } else {
                    CustomPackageChange.Removed(packageName)
                }
                emitChange(change)
            }
            saved
        }
    }
}

/** Coordinates package queries, manual mutations, custom directory edits, and background cleanup. */
class CleanerRepository internal constructor(
    context: Context,
    private val settings: CleanerSettings,
    private val sessionManager: PrivilegeSessionManager,
    private val dhizukuBridge: DhizukuBridge,
) {
    private val appContext = context.applicationContext

    /** Resolves stable Android profile identities independently of the package dump. */
    private val userManager = appContext.getSystemService(UserManager::class.java)

    /** Serializes custom list edits with confirmed manual package changes. */
    private val customPackagesMutex = Mutex()

    /** The APK that app_process loads for the privileged uninstall fallback. */
    private val fallbackApkPath: String? by lazy {
        try {
            appContext.packageManager.getApplicationInfo(appContext.packageName, 0).sourceDir
        } catch (_: Exception) {
            // The fallback is best-effort; an unreadable path must not mask the system error.
            null
        }
    }

    /** The selected backend and its current authorization state. */
    val connection: StateFlow<PrivilegeConnection> get() = sessionManager.connection

    /** Shares background mutations with the screen. */
    private val automaticChangesFlow = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Signals that background cleanup may have changed the screen's snapshot. */
    internal val automaticChanges: SharedFlow<Unit> = automaticChangesFlow.asSharedFlow()

    /** Shares custom directory edits across ViewModels so the cleaner stays synchronized. */
    private val customPackageChangesFlow = MutableSharedFlow<CustomPackageChange>(
        extraBufferCapacity = 8,
        onBufferOverflow = BufferOverflow.SUSPEND,
    )

    /** Emits after a custom package addition or removal is persisted. */
    internal val customPackageChanges: SharedFlow<CustomPackageChange> = customPackageChangesFlow.asSharedFlow()

    /** Rechecks Shizuku or the existing Root session without requesting authorization. */
    @MainThread
    fun refreshConnection() = sessionManager.refreshConnection()

    /** Saves the foreground user's choice and opens Root when selected. */
    suspend fun selectBackend(backend: PrivilegeBackend): Boolean = sessionManager.selectBackend(backend)

    /** Starts the selected authorization flow from the foreground. */
    suspend fun requestPermission() = sessionManager.requestPermission()

    /** Reads active package records for the app's Android user and other visible spaces. */
    suspend fun scan(): ScanSnapshot = sessionManager.withPackageCommands { commands, backend ->
        val manager = appContext.packageManager
        val customEntries = settings.readPreferences().customPackageNames.sorted().map(::customEntry)
        val rawSnapshot = scanPackages(commands, PackageDirectory.variants.values + customEntries, manager)
        // Eligibility is a pure path check, available on any backend so the UI can disable the
        // Magisk option for /data apps even before switching to Root.
        val resolver = MagiskOverlayWriter { PackageShellResult(-1, "unused") }
        val snapshot = rawSnapshot.copy(
            packages = rawSnapshot.packages.map { detected ->
                val eligible = resolver.resolve(detected.systemPath) is OverlayTargetResolution.Allowed
                detected.copy(magiskEligible = eligible)
            },
        )
        if (backend != PrivilegeBackend.ROOT) return@withPackageCommands snapshot
        // Verify every Magisk overlay against the real filesystem. A written module is not
        // proof that the overlay took effect, so the module path and APK presence are checked.
        val writer = magiskWriterOrNull() ?: return@withPackageCommands snapshot
        snapshot.copy(
            packages = snapshot.packages.map { detected ->
                val inspection = writer.inspect(detected.entry.packageName, detected.systemPath)
                if (!inspection.present) {
                    detected
                } else if (inspection.disabled) {
                    // Cancelled mount: if the APK is still present (never took effect) it looks
                    // like no mount; otherwise it is hidden and waits for reboot to return.
                    val state = if (inspection.apkStillExists) {
                        MagiskFreezeState.NONE
                    } else {
                        MagiskFreezeState.CANCELLED
                    }
                    detected.copy(magiskState = state, magiskDetail = inspection.detail)
                } else {
                    // Layer 1: path format only. Never use APK presence to judge a path anomaly.
                    val state = when {
                        !inspection.pathMatches || inspection.recordedPath == null ->
                            MagiskFreezeState.FAILED_WRONG_PATH
                        inspection.expectedPath != null && inspection.multipleLocations.isNotEmpty() ->
                            MagiskFreezeState.FAILED_MULTIPLE_PATHS
                        // Custom packages have no live expectedPath but a valid recorded path,
                        // which already passed pathMatches above — not an unsupported partition.
                        inspection.expectedPath == null && inspection.recordedPath == null ->
                            MagiskFreezeState.FAILED_UNSUPPORTED_PATH
                        else -> {
                            // Layer 2: reboot state, then APK presence.
                            val rebooted = rebootSeenSinceFreeze(detected.entry.packageName)
                            when {
                                !inspection.apkStillExists && rebooted -> MagiskFreezeState.ACTIVE
                                !inspection.apkStillExists && !rebooted -> MagiskFreezeState.FAILED_APK_ANOMALY
                                inspection.apkStillExists && !rebooted -> MagiskFreezeState.PENDING_REBOOT
                                else -> MagiskFreezeState.FAILED_NOT_APPLIED
                            }
                        }
                    }
                    detected.copy(magiskState = state, magiskDetail = inspection.detail)
                }
            },
        )
    }

    /**
     * Distinguishes "not rebooted yet" from "rebooted but still present" by comparing the
     * module file timestamp with the current boot time. A module older than this boot means
     * the device has already restarted since the module was written.
     */
    private fun rebootSeenSinceFreeze(packageName: String): Boolean {
        val moduleDir = "$MAGISK_MODULES_ROOT/${MagiskOverlayWriter.moduleId(packageName)}"
        val script = "stat -c %Y '$moduleDir/module.prop' 2>/dev/null; cat /proc/stat | grep '^btime' | awk '{print \$2}'"
        val output = sessionManager.runRootScript(script)?.output ?: return false
        val lines = output.lineSequence().map(String::trim).toList()
        val moduleTime = lines.firstOrNull()?.toLongOrNull() ?: return false
        val bootTime = lines.getOrNull(1)?.toLongOrNull() ?: return false
        return moduleTime < bootTime
    }

    /** Lists all Magisk overlay modules directly from the filesystem, independent of PMS. */
    suspend fun listMagiskModules(): List<MagiskModuleEntry> {
        val writer = magiskWriterOrNull() ?: return emptyList()
        val currentBoot = currentBootTime()
        val result = mutableListOf<MagiskModuleEntry>()
        for (moduleId in writer.listModuleIds()) {
            val (disabled, pendingRemoval) = writer.readFlags(moduleId)
            // If the mount was cancelled and the device has rebooted since, the app deletes
            // the module on this launch. Magisk itself never removes disabled modules.
            if (pendingRemoval) {
                val cancelBoot = writer.readCancelBootTime(moduleId)
                if (cancelBoot != null && currentBoot != null && currentBoot > cancelBoot) {
                    writer.removeModule(moduleId)
                    continue
                }
            }
            val packageName = writer.readPackageName(moduleId)
                ?: moduleId.removePrefix("tc_overlay_").replace('_', '.')
            val recordedPath = writer.readRecordedPath(moduleId)
            // The module's own recorded path is the only path source here: a frozen package is
            // hidden from PMS, so there is no live codePath to compare against. Validate the
            // recorded path's FORMAT, then use APK presence + reboot state for the status.
            val formatValid = recordedPath != null &&
                writer.resolve(recordedPath) is OverlayTargetResolution.Allowed
            // .replace leaves an empty directory, so check for a real .apk file inside.
            val apkExists = recordedPath != null && sessionManager.runRootScript(
                "find '$recordedPath' -maxdepth 1 -name '*.apk' 2>/dev/null | grep -q . && echo APK_PRESENT",
            )?.output?.contains("APK_PRESENT") == true
            val state = when {
                !formatValid -> MagiskFreezeState.FAILED_WRONG_PATH
                else -> {
                    val rebooted = rebootSeenSinceFreeze(packageName)
                    when {
                        !apkExists && rebooted -> MagiskFreezeState.ACTIVE
                        !apkExists && !rebooted -> MagiskFreezeState.FAILED_APK_ANOMALY
                        apkExists && !rebooted -> MagiskFreezeState.PENDING_REBOOT
                        else -> MagiskFreezeState.FAILED_NOT_APPLIED
                    }
                }
            }
            val detail = "module=$moduleId; recorded=$recordedPath; formatValid=$formatValid"
            result += MagiskModuleEntry(
                packageName, moduleId, recordedPath, state, detail, disabled, pendingRemoval, apkExists,
            )
        }
        return result
    }

    /** Reads the current boot time (btime) from /proc/stat. */
    private fun currentBootTime(): Long? {
        val output = sessionManager.runRootScript("grep '^btime' /proc/stat | awk '{print \$2}'")?.output
        return output?.lineSequence()?.map(String::trim)?.firstOrNull { it.isNotEmpty() }?.toLongOrNull()
    }

    /** Cancels a mount: writes Magisk's disable flag and marks the module for deletion. */
    suspend fun cancelMagiskMount(moduleId: String): Boolean {
        val writer = magiskWriterOrNull() ?: return false
        return writer.cancelMount(moduleId)
    }

    /** Re-enables a cancelled mount without a reboot. */
    suspend fun remountMagisk(moduleId: String): Boolean {
        val writer = magiskWriterOrNull() ?: return false
        return writer.remount(moduleId)
    }

    /** Removes one Magisk overlay module. Returns whether the removal was submitted. */
    suspend fun removeMagiskModule(moduleId: String): Boolean {
        val writer = magiskWriterOrNull() ?: return false
        return writer.removeModule(moduleId)
    }

    /** Verifies whether an exact package name exists in an actionable state on the device. */
    internal suspend fun lookupPackage(packageName: String): PackageEntry? = sessionManager.withPackageCommands { commands, _ ->
        require(isExactPackageName(packageName))
        when (commands.read(packageName).toLookupResult()) {
            is PackageLookupResult.Found -> PackageDirectory.variants[packageName] ?: customEntry(packageName)
            PackageLookupResult.Missing -> null
            PackageLookupResult.Unavailable -> error("Could not verify $packageName")
        }
    }

    /** Changes directory membership atomically once the mutex is acquired so committed writes always emit refresh events. */
    suspend fun setCustomPackage(packageName: String, included: Boolean): Boolean = commitCustomPackageChange(
        mutex = customPackagesMutex,
        packageName = packageName,
        included = included,
        persist = settings::setCustomPackage,
        emitChange = customPackageChangesFlow::emit,
    )

    /** Resolves an optional application label for a package already identified by the privileged service. */
    private fun customEntry(packageName: String): PackageEntry {
        val info = try {
            appContext.packageManager.getApplicationInfo(packageName, PackageManager.MATCH_UNINSTALLED_PACKAGES)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }
        return customEntry(packageName, info)
    }

    /** Other Android users' packages may be visible to the privileged service only by name. */
    private fun customEntry(packageName: String, info: ApplicationInfo?): PackageEntry {
        val label = info?.loadLabel(appContext.packageManager)?.toString()?.takeIf(String::isNotBlank)
        return PackageEntry(packageName, label ?: packageName, emptySet())
    }

    /** Applies the confirmed manual actions serially. */
    suspend fun change(
        targets: List<ChangeTarget>,
        action: PackageAction,
        expectedBackend: PrivilegeBackend? = null,
    ): List<ChangeOutcome> =
        sessionManager.withPackageCommands { commands, backend ->
            check(expectedBackend == null || expectedBackend == backend)
            customPackagesMutex.withLock {
                val preferences = settings.readPreferences()
                val managedNames = PackageDirectory.variants.keys + preferences.customPackageNames
                // A single overlay module covers every space of a package, so Magisk freeze/cancel
                // must execute once per package, not once per space. Cache the outcome by package
                // and reuse it for all space targets of the same package.
                val magiskOutcomes = mutableMapOf<String, ChangeOutcome>()
                targets.distinct().map { target ->
                    currentCoroutineContext().ensureActive()
                    if (target.packageName !in managedNames) {
                        return@map ChangeOutcome(target, false, ChangeFailure.NotManaged)
                    }
                    if (action != PackageAction.RESTORE && action != PackageAction.REMOUNT &&
                        target.packageName in CriticalSystemPackages.names
                    ) {
                        return@map ChangeOutcome(target, false, ChangeFailure.ProtectedSystemPackage)
                    }
                    // Magisk overlay freeze and its restore are filesystem operations, not package
                    // commands. Route them through the root shell writer with their own verification.
                    val needsMagisk = action == PackageAction.MAGISK_FREEZE ||
                        action == PackageAction.REMOUNT ||
                        (action == PackageAction.RESTORE && isFrozenByMagisk(target.packageName))
                    if (needsMagisk) {
                        val cached = magiskOutcomes[target.packageName]
                        if (cached != null) return@map cached.copy(target = target)
                        val outcome = changeThroughMagisk(commands, backend, target, action)
                        magiskOutcomes[target.packageName] = outcome
                        return@map outcome
                    }
                    val outcome = changePackage(
                        commands = commands,
                        backend = backend,
                        target = target,
                        action = action,
                        requireVerifiedSystemIdentity = false,
                        dhizukuFallbackEnabled = preferences.dhizukuFallbackEnabled,
                        submitDeniedFailure = ChangeFailure.SpaceStateUnverified,
                        canSubmit = {
                            val expectedSerial = target.userSerialNumber
                            expectedSerial == null || userSerialNumber(target.userId) == expectedSerial
                        },
                    )
                    val denialLog = outcome.denialLog
                    if (denialLog == null) {
                        outcome
                    } else {
                        outcome.copy(
                            denialLog = denialContext(target, backend, preferences.dhizukuFallbackEnabled) + denialLog,
                        )
                    }
                }
            }
        }

    /** Builds an overlay writer bound to the current verified Root shell, or null if Root is unusable. */
    private fun magiskWriterOrNull(): MagiskOverlayWriter? {
        if (!sessionManager.isRootReady()) return null
        return MagiskOverlayWriter { script ->
            sessionManager.runRootScript(script)
                ?: PackageShellResult(-1, "Error: Root shell unavailable.")
        }
    }

    /** Reports whether a Magisk overlay module currently hides [packageName]. */
    private fun isFrozenByMagisk(packageName: String): Boolean =
        magiskWriterOrNull()?.inspect(packageName, null)?.present == true

    /**
     * Writes or removes a Magisk overlay module for one target. A reboot is required for the
     * magic-mount to take effect, so success here means the module files were written correctly;
     * the follow-up scan reflects the real package state once Android restarts.
     */
    private fun changeThroughMagisk(
        commands: PackageCommands,
        backend: PrivilegeBackend,
        target: ChangeTarget,
        action: PackageAction,
    ): ChangeOutcome {
        if (backend != PrivilegeBackend.ROOT) {
            return ChangeOutcome(target, false, ChangeFailure.MagiskRequiresRoot)
        }
        val writer = magiskWriterOrNull()
            ?: return ChangeOutcome(target, false, ChangeFailure.ShizukuDisconnected)
        val submitted: Boolean
        val detail: String
        var restoreNoReboot = false
        var restoreReboot = false
        var remountNoReboot = false
        if (action == PackageAction.MAGISK_FREEZE) {
            val detectedPath = commands.read(target.packageName).let { reading ->
                (reading as? com.eynnzerr.telemetrycleaner.data.packagemanager.PackageReading.Found)
                    ?.record?.codePath
            }
            when (writer.resolve(detectedPath)) {
                OverlayTargetResolution.DataPartition ->
                    return ChangeOutcome(target, false, ChangeFailure.MagiskDataPartition)
                is OverlayTargetResolution.Rejected ->
                    return ChangeOutcome(target, false, ChangeFailure.MagiskPathUnavailable)
                is OverlayTargetResolution.Allowed -> Unit
            }
            val result = writer.freeze(target.packageName, detectedPath)
            submitted = result.submitted
            detail = result.detail
        } else if (action == PackageAction.REMOUNT) {
            // Re-enable a cancelled overlay by removing its disable/pending_removal markers.
            // If the APK is still hidden the mount resumes immediately; otherwise it needs reboot.
            remountNoReboot = !writer.inspect(target.packageName, null).apkStillExists
            val moduleId = MagiskOverlayWriter.moduleId(target.packageName)
            submitted = writer.remount(moduleId)
            detail = if (submitted) "MAGISK_REMOUNT_OK ${target.packageName}"
            else "MAGISK_REMOUNT_FAILED ${target.packageName}"
        } else {
            // Restoring from the main list is the same operation as "Cancel mount" in the
            // manager: write the disable/pending_removal markers instead of deleting the module.
            // If the APK is still visible the mount never took effect and no reboot is needed;
            // otherwise the APK returns only after reboot.
            val apkStillVisible = writer.inspect(target.packageName, null).apkStillExists
            restoreNoReboot = apkStillVisible
            restoreReboot = !apkStillVisible
            val moduleId = MagiskOverlayWriter.moduleId(target.packageName)
            submitted = writer.cancelMount(moduleId)
            detail = if (submitted) "MAGISK_CANCEL_OK ${target.packageName}"
            else "MAGISK_CANCEL_FAILED ${target.packageName}"
        }
        return ChangeOutcome(
            target = target,
            success = submitted,
            failure = if (submitted) null else ChangeFailure.StateUnverified,
            denialLog = detail,
            magiskOverlay = action == PackageAction.MAGISK_FREEZE,
            magiskRestoreNoReboot = restoreNoReboot,
            magiskRestoreReboot = restoreReboot,
            magiskRemount = action == PackageAction.REMOUNT,
            magiskRemountNoReboot = remountNoReboot,
        )
    }

    /** Scans opted-in spaces and records each background removal result as it becomes known. */
    internal suspend fun autoCleanup(
        history: AutoCleanupHistoryStore,
        expectedBackend: PrivilegeBackend,
    ): AutoCleanupResult =
        sessionManager.withPackageCommands { commands, backend ->
            check(backend == expectedBackend)
            val operationContext = currentCoroutineContext()
            val initialPreferences = settings.readPreferences()
            if (!initialPreferences.autoCleanupEnabled) {
                return@withPackageCommands AutoCleanupResult(hasSpaces = false, outcomes = emptyList())
            }
            val snapshot = scanPackages(commands, PackageDirectory.autoCleanupNames.map(PackageDirectory.variants::getValue))
            val users = snapshot.users.associateBy(AndroidUser::id)
            val spaces = initialPreferences.selectedUsers(snapshot)
            val targets = snapshot.targetsFor(
                action = PackageAction.UNINSTALL,
                selectedUserIds = spaces,
                includeDisabledForUninstall = false,
            )
            val hasUnverifiedPackages = snapshot.packages.any { detected ->
                spaces.any { detected.users[it] == PackageState.UNKNOWN }
            }
            var submittedChange = false
            try {
                val outcomes = targets.map { target ->
                    operationContext.ensureActive()
                    val user = users.getValue(target.userId)
                    var allowedToSubmit: Boolean? = null
                    val outcome = changePackage(
                        commands = commands,
                        backend = backend,
                        target = target,
                        action = PackageAction.UNINSTALL,
                        dhizukuFallbackEnabled = initialPreferences.dhizukuFallbackEnabled,
                    ) {
                        val serial = userSerialNumber(user.id)
                        operationContext.ensureActive()
                        val latest = settings.readPreferences()
                        operationContext.ensureActive()
                        val allowed = latest.autoCleanupEnabled &&
                            serial == user.serialNumber && latest.includes(user, snapshot.currentUserId)
                        allowedToSubmit = allowedToSubmit == true || allowed
                        if (allowed) submittedChange = true
                        allowed
                    }
                    // An already absent package needs no removal. A changed scope cancels submission.
                    if (allowedToSubmit == true || (allowedToSubmit == null && !outcome.success)) {
                        withContext(NonCancellable) {
                            history.recordRemoval(
                                AutoCleanupRemoval(System.currentTimeMillis(), target.packageName, user, outcome.success),
                            )
                        }
                    }
                    outcome
                }
                AutoCleanupResult(spaces.isNotEmpty(), outcomes, hasUnverifiedPackages)
            } finally {
                if (submittedChange) automaticChangesFlow.tryEmit(Unit)
            }
        }

    /** Reads a current snapshot while the caller holds the shared operation lock. */
    private suspend fun scanPackages(
        commands: PackageCommands,
        entries: Collection<PackageEntry>,
        permissionManager: PackageManager? = null,
    ): ScanSnapshot {
        // Android allocates a range of 100,000 UIDs to each user, including profiles.
        val snapshot = commands.scan(Process.myUid() / PER_USER_RANGE, entries, permissionManager)
        return snapshot.copy(users = snapshot.users.map { it.copy(serialNumber = userSerialNumber(it.id)) })
    }

    /** Returns null when the platform cannot identify this profile. */
    private fun userSerialNumber(userId: Int): Long? = try {
        val handle = UserHandle.getUserHandleForUid(userId * PER_USER_RANGE)
        userManager?.getSerialNumberForUser(handle)?.takeIf { it >= 0 }
    } catch (_: Exception) {
        null
    }

    /** Submits one verified change and converts platform failures into per-target outcomes. */
    private suspend fun changePackage(
        commands: PackageCommands,
        backend: PrivilegeBackend,
        target: ChangeTarget,
        action: PackageAction,
        requireVerifiedSystemIdentity: Boolean = true,
        dhizukuFallbackEnabled: Boolean = false,
        submitDeniedFailure: ChangeFailure? = null,
        canSubmit: suspend () -> Boolean = { true },
    ): ChangeOutcome = try {
        if (backend == PrivilegeBackend.SHIZUKU && !sessionManager.isShizukuBinderAlive()) {
            ChangeOutcome(target, false, ChangeFailure.ShizukuDisconnected)
        } else {
            val currentUserId = Process.myUid() / PER_USER_RANGE
            val isMainSpaceShizuku = backend == PrivilegeBackend.SHIZUKU && target.userId == currentUserId
            val allowDhizukuFallback = isMainSpaceShizuku && dhizukuFallbackEnabled
            val allowDhizukuUnhide = action == PackageAction.RESTORE &&
                isMainSpaceShizuku &&
                (dhizukuFallbackEnabled || dhizukuBridge.isReadyNow())
            commands.change(
                target = target,
                action = action,
                requireVerifiedSystemIdentity = requireVerifiedSystemIdentity,
                captureDenialLog = !requireVerifiedSystemIdentity && action == PackageAction.UNINSTALL,
                canSubmit = canSubmit,
                submitDeniedFailure = submitDeniedFailure,
                deleteThroughAppProcess = if (backend == PrivilegeBackend.SHIZUKU) ::uninstallThroughShizuku else null,
                deleteThroughDhizuku = if (allowDhizukuFallback) dhizukuBridge::uninstall else null,
                hideThroughDhizuku = if (allowDhizukuFallback) { pkg, uid ->
                    dhizukuBridge.setApplicationHidden(pkg, uid, hidden = true)
                } else {
                    null
                },
                unhideThroughDhizuku = if (allowDhizukuUnhide) { pkg, uid ->
                    dhizukuBridge.setApplicationHidden(pkg, uid, hidden = false)
                } else {
                    null
                },
                installExistingThroughDhizuku = if (allowDhizukuFallback) dhizukuBridge::installExistingPackage else null,
                allowShellUnhide = backend == PrivilegeBackend.ROOT,
            )
        }
    } catch (_: SecurityException) {
        ChangeOutcome(target, false, ChangeFailure.SpaceOperationDenied)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
        ChangeOutcome(target, false, ChangeFailure.StateUnverified)
    }

    /** Runs the existing shell UID uninstall fallback through Shizuku with an exact 32-bit version constraint. */
    private fun uninstallThroughShizuku(
        packageName: String,
        userId: Int,
        expectedVersionCode: Int,
    ): PackageFallbackResult =
        fallbackApkPath?.let { PackageFallback.uninstall(it, packageName, userId, expectedVersionCode) }
            ?: PackageFallbackResult(false, "Helper APK unavailable")

    /** Adds the device, caller and effective restriction needed to interpret a denial. */
    private fun denialContext(
        target: ChangeTarget,
        backend: PrivilegeBackend,
        dhizukuFallbackEnabled: Boolean,
    ): String = buildString {
        val handle = UserHandle.getUserHandleForUid(target.userId * PER_USER_RANGE)
        val noUninstallApps = runCatching {
            userManager?.getUserRestrictions(handle)?.getBoolean(UserManager.DISALLOW_UNINSTALL_APPS)
        }.getOrNull()
        val uid = sessionManager.currentUid(backend)
        appendLine("TelemetryCleaner ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        appendLine("Build: ${Build.DISPLAY} (${Build.FINGERPRINT})")
        appendLine("Backend: ${backend.name}, UID: ${uid ?: "unknown"}")
        if (backend == PrivilegeBackend.SHIZUKU) {
            appendLine(
                "Dhizuku enhancement: enabled=$dhizukuFallbackEnabled, status=${dhizukuBridge.status.value}, " +
                    "owner=${dhizukuBridge.ownerPackageNameOrNull() ?: "none"}",
            )
        }
        appendLine("Effective no_uninstall_apps for user ${target.userId}: ${noUninstallApps ?: "unknown"}")
    }

    private companion object {
        const val PER_USER_RANGE = 100_000
        const val MAGISK_MODULES_ROOT = "/data/adb/modules"
    }
}
