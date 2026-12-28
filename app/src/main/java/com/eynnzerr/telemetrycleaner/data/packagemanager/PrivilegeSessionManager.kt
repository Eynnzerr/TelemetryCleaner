package com.eynnzerr.telemetrycleaner.data.packagemanager

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.util.Log
import androidx.annotation.MainThread
import com.eynnzerr.telemetrycleaner.data.PrivilegeBackend
import com.eynnzerr.telemetrycleaner.data.PrivilegeConnection
import com.eynnzerr.telemetrycleaner.data.PrivilegeStatus
import com.eynnzerr.telemetrycleaner.data.packagemanager.adb.AdbShellExecutor
import com.eynnzerr.telemetrycleaner.data.packagemanager.adb.AdbPairOutcome
import com.eynnzerr.telemetrycleaner.data.packagemanager.adb.AdbWirelessConnection
import com.eynnzerr.telemetrycleaner.data.preferences.CleanerSettings
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

/**
 * Owns the process-wide privilege backend lifecycle (Shizuku Binder or Root shell)
 * and serializes package-service operations across the UI and foreground service.
 */
internal class PrivilegeSessionManager(
    context: Context,
    private val settings: CleanerSettings,
) {
    private val appContext = context.applicationContext

    /** Serializes scans, changes, and backend switches across the screen and service. */
    private val packageMutex = Mutex()

    /** Orders backend switching and Root connection attempts. */
    private val backendMutex = Mutex()

    /** Keeps a foreground-authorized session alive across screen and service recreation. */
    private val connectionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** The process-local Root session, replaced while holding [packageMutex]. */
    private var rootExecutor: RootPackageExecutor? = null

    /** This phone's Wireless debugging pairing and ADB shell transport. */
    private val adbConnection = AdbWirelessConnection(appContext)

    /** The active ADB shell, replaced while holding [packageMutex]. */
    private var adbExecutor: AdbShellExecutor? = null

    /** Reconnects and checks the ADB transport while this backend stays selected. */
    private var adbKeepAlive: Job? = null

    /** Serializes ADB connection attempts and pairing. */
    private val adbConnectMutex = Mutex()

    /** Prevents Shizuku callbacks from publishing a connection before loading the saved backend. */
    private var selectionLoaded = false

    /** Holds the current choice and authorization state as one snapshot. */
    private val mutableConnection = MutableStateFlow(
        PrivilegeConnection(
            if (adbConnection.isSupported()) PrivilegeBackend.ADB else PrivilegeBackend.SHIZUKU,
            PrivilegeStatus.CONNECTING,
        ),
    )

    /** The selected backend and its current authorization state. */
    val connection: StateFlow<PrivilegeConnection> = mutableConnection.asStateFlow()

    private val binderReceived = Shizuku.OnBinderReceivedListener { refreshConnection() }
    private val binderDead = Shizuku.OnBinderDeadListener { refreshConnection() }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
        if (requestCode == PERMISSION_REQUEST) refreshConnection()
    }

    /** Loads the persisted choice once without requesting Root from a service or boot receiver. */
    private val loadSelection = connectionScope.launch {
        val saved = withContext(Dispatchers.IO) { settings.readSavedPrivilegeBackend() }
        val backend = saved?.takeIf { it != PrivilegeBackend.ADB || adbConnection.isSupported() }
            ?: detectInitialBackend()
        selectionLoaded = true
        mutableConnection.value = disconnectedConnection(backend)
        if (backend == PrivilegeBackend.ADB) connectAdb()
    }

    /**
     * Picks the lightest setup that is already usable. A manually selected backend is persisted
     * separately and never arrives here. Root is probed only from a foreground process so a
     * boot-time service does not trigger a root-manager prompt.
     */
    private suspend fun detectInitialBackend(): PrivilegeBackend = withContext(Dispatchers.IO) {
        when {
            adbConnection.isSupported() && adbConnection.isPaired() -> PrivilegeBackend.ADB
            SHIZUKU_PACKAGES.any(::isPackageInstalled) -> PrivilegeBackend.SHIZUKU
            isAppInForeground() && isRootAvailable() -> PrivilegeBackend.ROOT
            // Android 9/10 have no Wireless debugging: behave like the pre-ADB app and fall
            // back to the existing Shizuku flow instead of offering a backend that cannot work.
            adbConnection.isSupported() -> PrivilegeBackend.ADB
            else -> PrivilegeBackend.SHIZUKU
        }
    }

    private fun isAppInForeground(): Boolean = runCatching {
        val info = appContext.getSystemService(ActivityManager::class.java)
            ?.runningAppProcesses
            ?.firstOrNull { it.pid == Process.myPid() }
        info != null && info.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }.getOrDefault(false)

    private fun isRootAvailable(): Boolean = runCatching {
        RootPackageExecutor.open().close()
        true
    }.getOrDefault(false)

    init {
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
    }

    /** Rechecks Shizuku or the existing Root session without requesting authorization. */
    @MainThread
    fun refreshConnection() {
        if (!selectionLoaded) return
        val current = connection.value
        when (current.backend) {
            PrivilegeBackend.SHIZUKU -> mutableConnection.value = current.copy(status = shizukuStatus())
            PrivilegeBackend.ROOT -> if (current.status == PrivilegeStatus.READY && rootExecutor?.isAlive() != true) {
                mutableConnection.compareAndSet(current, current.copy(status = PrivilegeStatus.STOPPED))
            }
            PrivilegeBackend.ADB -> if (current.status != PrivilegeStatus.CONNECTING) {
                connectionScope.launch { connectAdb() }
            }
        }
    }

    /** Saves the foreground user's choice and opens Root when selected. */
    suspend fun selectBackend(backend: PrivilegeBackend): Boolean = withContext(Dispatchers.Main.immediate) {
        loadSelection.join()
        if (backend == PrivilegeBackend.ADB && !adbConnection.isSupported()) return@withContext false
        backendMutex.withLock backendChange@{
            if (connection.value.backend != backend) {
                val saved = packageMutex.withLock {
                    withContext(NonCancellable) {
                        if (!settings.setPrivilegeBackend(backend)) return@withContext false
                        val previousRoot = rootExecutor
                        rootExecutor = null
                        adbKeepAlive?.cancel()
                        adbKeepAlive = null
                        adbExecutor = null
                        adbConnection.close()
                        mutableConnection.value = disconnectedConnection(backend)
                        previousRoot?.close()
                        true
                    }
                }
                if (!saved) return@backendChange false
            }
            if (backend == PrivilegeBackend.ROOT) connectRoot()
            if (backend == PrivilegeBackend.ADB) connectAdb()
            true
        }
    }

    /** Starts the selected authorization flow from the foreground. */
    suspend fun requestPermission(): Unit = withContext(Dispatchers.Main.immediate) {
        loadSelection.join()
        val current = connection.value
        if (current.backend == PrivilegeBackend.ADB && !adbConnection.isSupported()) return@withContext
        when (current.backend) {
            PrivilegeBackend.ROOT -> connectRoot()
            PrivilegeBackend.SHIZUKU -> if (current.status == PrivilegeStatus.PERMISSION_REQUIRED) {
                try {
                    Shizuku.requestPermission(PERMISSION_REQUEST)
                } catch (_: RuntimeException) {
                    refreshConnection()
                }
            }
            PrivilegeBackend.ADB -> connectAdb()
        }
    }

    /** Resolves one ready backend under the operation lock and holds it for the whole operation. */
    suspend fun <T> withPackageCommands(
        operation: suspend (PackageCommands, PrivilegeBackend) -> T,
    ): T = withContext(Dispatchers.IO) {
        packageMutex.withLock {
            val current = connection.value
            val executor = when (current.backend) {
                PrivilegeBackend.SHIZUKU -> PackageBinder
                PrivilegeBackend.ROOT -> rootExecutor
                PrivilegeBackend.ADB -> adbExecutor
            }
            try {
                check(current.status == PrivilegeStatus.READY && executor != null)
                operation(PackageCommands(executor), current.backend)
            } finally {
                if (current.status == PrivilegeStatus.READY && executor is RootPackageExecutor && !executor.isAlive()) {
                    mutableConnection.compareAndSet(current, current.copy(status = PrivilegeStatus.STOPPED))
                }
                if (current.status == PrivilegeStatus.READY && executor is AdbShellExecutor &&
                    !adbConnection.isAlive(executor)
                ) {
                    mutableConnection.compareAndSet(current, current.copy(status = PrivilegeStatus.STOPPED))
                }
            }
        }
    }

    /** Reports whether the Shizuku binder is currently reachable. */
    fun isShizukuBinderAlive(): Boolean = Shizuku.pingBinder()

    /** Returns the effective UID for diagnostics on the active privilege backend. */
    fun currentUid(backend: PrivilegeBackend): Int? = when (backend) {
        PrivilegeBackend.SHIZUKU -> runCatching { Shizuku.getUid().takeIf { it >= 0 } }.getOrNull()
        PrivilegeBackend.ROOT -> 0
        PrivilegeBackend.ADB -> 2000
    }

    /**
     * Pairs this phone's Wireless debugging server with the code shown by Android.
     *
     * [port] is the pairing port already discovered by the notification service. The return
     * value distinguishes a rejected code so the notification can ask for it again in place.
     */
    suspend fun pairAdb(code: String, port: Int? = null): AdbPairOutcome {
        loadSelection.join()
        if (!adbConnection.isSupported()) return AdbPairOutcome.FAILED
        return adbConnectMutex.withLock {
            val onAdb = connection.value.backend == PrivilegeBackend.ADB
            if (onAdb) mutableConnection.value = connection.value.copy(status = PrivilegeStatus.CONNECTING)
            val outcome = withContext(Dispatchers.IO) { adbConnection.pair(code, port) }
            if (outcome != AdbPairOutcome.PAIRED) {
                if (onAdb) mutableConnection.value = connection.value.copy(status = PrivilegeStatus.ERROR)
                return@withLock outcome
            }
            // The user switched away while the notification collected the code; keep their choice.
            if (!onAdb) return@withLock outcome
            val executor = withContext(Dispatchers.IO) { adbConnection.connect() }
            packageMutex.withLock { adbExecutor = executor }
            mutableConnection.value = connection.value.copy(
                status = if (executor != null) PrivilegeStatus.READY else PrivilegeStatus.STOPPED,
            )
            if (adbConnection.isPaired()) startAdbKeepAlive()
            outcome
        }
    }

    /** Saves a manual ADB fixed port; null restores automatic port selection. */
    suspend fun setAdbFixedPort(port: Int?) {
        if (!adbConnection.isSupported()) return
        adbConnection.setFixedPort(port)
        if (connection.value.backend == PrivilegeBackend.ADB) connectAdb()
    }

    /** Opens the ADB transport in the background and publishes its state. */
    @MainThread
    private fun connectAdb() {
        if (!selectionLoaded || !adbConnection.isSupported() ||
            connection.value.backend != PrivilegeBackend.ADB
        ) return
        connectionScope.launch {
            adbConnectMutex.withLock {
                if (connection.value.backend != PrivilegeBackend.ADB) return@withLock
                if (connection.value.status == PrivilegeStatus.CONNECTING) return@withLock
                mutableConnection.value = connection.value.copy(status = PrivilegeStatus.CONNECTING)
                val executor = withContext(Dispatchers.IO) {
                    runCatching { adbConnection.connect() }
                        .onFailure { Log.w(TAG, "ADB connect attempt failed", it) }
                        .getOrNull()
                }
                packageMutex.withLock {
                    if (connection.value.backend != PrivilegeBackend.ADB) {
                        withContext(Dispatchers.IO) { adbConnection.close() }
                        return@withLock
                    }
                    adbExecutor = executor
                    val status = when {
                        executor != null -> PrivilegeStatus.READY
                        !adbConnection.isSupported() -> PrivilegeStatus.MISSING
                        !adbConnection.isPaired() -> PrivilegeStatus.PERMISSION_REQUIRED
                        else -> PrivilegeStatus.STOPPED
                    }
                    mutableConnection.value = connection.value.copy(status = status)
                }
                if (adbConnection.isPaired()) startAdbKeepAlive()
            }
        }
    }

    /** Periodically verifies the ADB transport and reconnects while this backend is selected. */
    private fun startAdbKeepAlive() {
        adbKeepAlive?.cancel()
        adbKeepAlive = connectionScope.launch {
            while (isActive) {
                val state = connection.value
                if (state.backend != PrivilegeBackend.ADB) return@launch
                delay(if (state.status == PrivilegeStatus.READY) READY_CHECK_INTERVAL_MS else RETRY_INTERVAL_MS)
                if (connection.value.backend != PrivilegeBackend.ADB) return@launch
                when (connection.value.status) {
                    PrivilegeStatus.READY -> {
                        val executor = adbExecutor
                        val alive = executor != null && withContext(Dispatchers.IO) {
                            adbConnection.isAlive(executor)
                        }
                        if (!alive) {
                            Log.i(TAG, "ADB keepalive lost the transport")
                            withContext(Dispatchers.IO) { adbConnection.close() }
                            packageMutex.withLock { if (adbExecutor === executor) adbExecutor = null }
                            mutableConnection.value = connection.value.copy(status = PrivilegeStatus.STOPPED)
                        }
                    }
                    PrivilegeStatus.STOPPED, PrivilegeStatus.ERROR -> {
                        if (!adbConnection.isPaired()) continue
                        val executor = withContext(Dispatchers.IO) {
                            runCatching { adbConnection.connect() }.getOrNull()
                        }
                        if (executor != null) {
                            Log.i(TAG, "ADB reconnect succeeded")
                            packageMutex.withLock { adbExecutor = executor }
                            mutableConnection.value = connection.value.copy(status = PrivilegeStatus.READY)
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    /** Opens one Root session outside the package lock so authorization cannot hold up an operation. */
    @MainThread
    private fun connectRoot() {
        val current = connection.value
        if (current.status == PrivilegeStatus.CONNECTING || current.status == PrivilegeStatus.READY) return
        val connecting = current.copy(status = PrivilegeStatus.CONNECTING)
        mutableConnection.value = connecting
        connectionScope.launch {
            backendMutex.withLock {
                if (connection.value != connecting) return@withLock
                val executor = withContext(Dispatchers.IO) {
                    try {
                        RootPackageExecutor.open()
                    } catch (failure: Exception) {
                        Log.w(TAG, "Unable to open a Root session", failure)
                        null
                    }
                }
                packageMutex.withLock {
                    rootExecutor?.close()
                    rootExecutor = executor
                    mutableConnection.value = connecting.copy(
                        status = if (executor == null) PrivilegeStatus.ERROR else PrivilegeStatus.READY,
                    )
                }
            }
        }
    }

    /** Restores the selected backend without opening a Root session. */
    private fun disconnectedConnection(backend: PrivilegeBackend): PrivilegeConnection =
        PrivilegeConnection(
            backend,
            when (backend) {
                PrivilegeBackend.SHIZUKU -> shizukuStatus()
                PrivilegeBackend.ROOT -> PrivilegeStatus.STOPPED
                PrivilegeBackend.ADB -> when {
                    !adbConnection.isSupported() -> PrivilegeStatus.MISSING
                    !adbConnection.isPaired() -> PrivilegeStatus.PERMISSION_REQUIRED
                    else -> PrivilegeStatus.STOPPED
                }
            },
        )

    /** Resolves the current Shizuku connection and permission state. */
    private fun shizukuStatus(): PrivilegeStatus = try {
        when {
            !Shizuku.pingBinder() -> unavailableShizukuStatus()
            Shizuku.isPreV11() -> PrivilegeStatus.ERROR
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> PrivilegeStatus.PERMISSION_REQUIRED
            else -> PrivilegeStatus.READY
        }
    } catch (_: RuntimeException) {
        if (Shizuku.pingBinder()) PrivilegeStatus.ERROR else unavailableShizukuStatus()
    }

    /** Distinguishes an absent Shizuku installation from a stopped connection. */
    private fun unavailableShizukuStatus(): PrivilegeStatus =
        if (SHIZUKU_PACKAGES.any(::isPackageInstalled)) PrivilegeStatus.STOPPED else PrivilegeStatus.MISSING

    private fun isPackageInstalled(packageName: String): Boolean = try {
        appContext.packageManager.getApplicationInfo(packageName, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    private companion object {
        /** Identifies backend connection failures in logcat. */
        const val TAG = "PrivilegeSessionManager"

        val SHIZUKU_PACKAGES = listOf("moe.shizuku.privileged.api", "af.shizuku.plus.api")
        const val PERMISSION_REQUEST = 31
        const val READY_CHECK_INTERVAL_MS = 30_000L
        const val RETRY_INTERVAL_MS = 15_000L
    }
}
