package com.eynnzerr.telemetrycleaner.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.app.ServiceCompat
import com.eynnzerr.telemetrycleaner.MainActivity
import com.eynnzerr.telemetrycleaner.R
import com.eynnzerr.telemetrycleaner.data.PrivilegeBackend
import com.eynnzerr.telemetrycleaner.data.PrivilegeStatus
import com.eynnzerr.telemetrycleaner.data.isAdbWirelessSupported
import com.eynnzerr.telemetrycleaner.data.packagemanager.PrivilegeSessionManager
import com.eynnzerr.telemetrycleaner.data.packagemanager.adb.AdbMdns
import com.eynnzerr.telemetrycleaner.data.packagemanager.adb.AdbPairOutcome
import com.eynnzerr.telemetrycleaner.data.packagemanager.adb.normalizeAdbPairingCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * Lets the user type the one-time Wireless debugging pairing code from a notification.
 *
 * The system pairing dialog closes as soon as the user leaves it, so entering the code inside
 * TelemetryCleaner required keeping the app in a floating window. Like Shizuku, this foreground
 * service watches `_adb-tls-pairing._tcp` and posts a high-importance notification with a
 * [RemoteInput] action once the pairing server appears. The reply carries the discovered port,
 * so the code is verified on loopback without keeping the app on screen. Searching, rejected
 * codes, and failures all stay visible in the notification shade.
 */
class AdbPairingService : Service() {
    /** The process-wide session used for pairing and updating the visible connection state. */
    private val sessionManager: PrivilegeSessionManager by inject()

    /** Owns discovery and the pairing call; cancelled when the service is destroyed. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val notifications: NotificationManager
        get() = getSystemService(NotificationManager::class.java)

    /** Runs mDNS discovery for the pairing server. */
    private var searchJob: Job? = null

    /** Runs the single pairing attempt and owns its notification updates. */
    private var pairingJob: Job? = null

    /** Whether this instance already called startForeground for its current start request. */
    private var promoted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isAdbWirelessSupported(Build.VERSION.SDK_INT)) {
            stopPairing()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_START -> startSearch()
            ACTION_REPLY -> {
                val port = intent.getIntExtra(EXTRA_PORT, -1)
                val code = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(EXTRA_CODE)?.toString().orEmpty()
                val digits = normalizeAdbPairingCode(code).length
                Log.i(TAG, "notification pairing reply digits=$digits port=$port")
                if (port > 0) submitCode(code, port) else startSearch()
            }
            ACTION_STOP -> stopPairing()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        searchJob?.cancel()
        pairingJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    /** Starts watching for the system pairing service and shows search progress. */
    private fun startSearch() {
        searchJob?.cancel()
        searchJob = null
        pairingJob?.cancel()
        pairingJob = null
        if (!promote(searchingNotification())) return
        searchJob = scope.launch {
            val service = AdbMdns.findService(
                context = applicationContext,
                serviceType = AdbMdns.PAIRING_SERVICE,
                timeoutMillis = SEARCH_TIMEOUT_MS,
                namePrefix = "adb-",
                localOnly = true,
            )
            if (service == null) {
                Log.i(TAG, "no pairing service found")
                postResult(
                    title = getString(R.string.adb_pairing_service_failed_title),
                    text = getString(R.string.adb_pairing_service_not_found),
                    retrySearch = true,
                )
            } else {
                Log.i(TAG, "pairing service found at ${service.host}:${service.port}")
                promptCode(service.port, notice = 0)
            }
        }
    }

    /** Shows the RemoteInput action for [port]; [notice] replaces the default hint when non-zero. */
    private fun promptCode(port: Int, @StringRes notice: Int) {
        val notification = promptNotification(port, notice)
        if (promoted) {
            notifications.notify(NOTIFICATION_ID, notification)
        } else if (!promote(notification)) {
            return
        }
    }

    /** Validates the replied code and pairs against the discovered pairing port. */
    private fun submitCode(rawCode: String, port: Int) {
        searchJob?.cancel()
        searchJob = null
        pairingJob?.cancel()
        val code = normalizeAdbPairingCode(rawCode)
        if (!promote(workingNotification())) return
        if (code.length != 6) {
            promptCode(port, R.string.adb_pairing_service_invalid_code)
            return
        }
        pairingJob = scope.launch {
            val outcome = runCatching { sessionManager.pairAdb(code, port) }
                .onFailure { Log.w(TAG, "pairing attempt failed", it) }
                .getOrElse { AdbPairOutcome.FAILED }
            Log.i(TAG, "pairing outcome=$outcome")
            when (outcome) {
                AdbPairOutcome.PAIRED -> {
                    val state = sessionManager.connection.value
                    val connected = state.backend == PrivilegeBackend.ADB && state.status == PrivilegeStatus.READY
                    postResult(
                        title = getString(R.string.adb_pairing_service_success_title),
                        text = getString(
                            if (connected) {
                                R.string.adb_pairing_service_success_connected
                            } else {
                                R.string.adb_pairing_service_success_text
                            },
                        ),
                        retrySearch = false,
                    )
                }
                AdbPairOutcome.INVALID_CODE -> promptCode(port, R.string.adb_pairing_service_wrong_code)
                AdbPairOutcome.NOT_FOUND -> postResult(
                    title = getString(R.string.adb_pairing_service_failed_title),
                    text = getString(R.string.adb_pairing_service_not_found),
                    retrySearch = true,
                )
                AdbPairOutcome.FAILED -> postResult(
                    title = getString(R.string.adb_pairing_service_failed_title),
                    text = getString(R.string.adb_pairing_service_failed_generic),
                    retrySearch = true,
                )
            }
        }
    }

    /** Replaces the foreground notification with a dismissible result and stops the service. */
    private fun postResult(title: String, text: String, retrySearch: Boolean) {
        val builder = baseNotification(title, text).setAutoCancel(true).setOngoing(false)
        if (retrySearch) {
            builder.addAction(
                R.drawable.ic_refresh,
                getString(R.string.adb_pairing_service_retry),
                retrySearchPendingIntent(),
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        promoted = false
        notifications.notify(NOTIFICATION_ID, builder.build())
        stopSelf()
    }

    /** Cancels work and removes the notification, e.g. when the user taps Stop. */
    private fun stopPairing() {
        searchJob?.cancel()
        searchJob = null
        pairingJob?.cancel()
        pairingJob = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        promoted = false
        notifications.cancel(NOTIFICATION_ID)
        stopSelf()
    }

    /** Promotes this service to foreground, or updates its notification once already promoted. */
    private fun promote(notification: Notification): Boolean {
        if (promoted) {
            notifications.notify(NOTIFICATION_ID, notification)
            return true
        }
        return try {
            // Android 9-13 have no special-use foreground service type.
            @Suppress("DEPRECATION")
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
            promoted = true
            true
        } catch (failure: RuntimeException) {
            Log.w(TAG, "Unable to promote the pairing service", failure)
            stopSelf()
            false
        }
    }

    /** Creates the high-importance, silent channel needed for a RemoteInput notification action. */
    private fun createChannel() {
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.adb_pairing_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(null, null)
                setShowBadge(false)
                setAllowBubbles(false)
            },
        )
    }

    private fun baseNotification(title: String, text: String?): NotificationCompat.Builder =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_refresh)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openAppPendingIntent())
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOnlyAlertOnce(false)

    private fun searchingNotification(): Notification =
        baseNotification(
            getString(R.string.adb_pairing_service_searching_title),
            getString(R.string.adb_pairing_service_searching_text),
        )
            .setOngoing(true)
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.adb_pairing_service_stop),
                stopPendingIntent(),
            )
            .build()

    private fun workingNotification(): Notification =
        baseNotification(getString(R.string.adb_pairing_service_working_title), null)
            .setOngoing(true)
            .setProgress(0, 0, true)
            .build()

    private fun promptNotification(port: Int, @StringRes notice: Int): Notification {
        val remoteInput = RemoteInput.Builder(EXTRA_CODE)
            .setLabel(getString(R.string.adb_pairing_code))
            .build()
        val reply = PendingIntent.getForegroundService(
            this,
            REQUEST_REPLY,
            replyIntent(port),
            mutableFlags(),
        )
        val inputAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_edit,
            getString(R.string.adb_pairing_service_input_action),
            reply,
        )
            .addRemoteInput(remoteInput)
            .build()
        val text = if (notice != 0) {
            getString(notice)
        } else {
            getString(R.string.adb_pairing_service_found_text)
        }
        val bigText = if (notice != 0) text else getString(R.string.adb_pairing_service_found_big_text)
        // One plain notification card with a single reply action (no conversation header and no
        // second "stop" action, so it never looks like two grouped notifications). Android's public
        // notification API has no persistent editable field: once the reply action is tapped,
        // SystemUI inserts its inline text field and send button in this card.
        return baseNotification(getString(R.string.adb_pairing_service_found_title), text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setOngoing(true)
            .addAction(inputAction)
            .build()
    }

    /** RemoteInput requires a mutable PendingIntent; the flags are version-gated like Shizuku's. */
    private fun mutableFlags(): Int = PendingIntent.FLAG_UPDATE_CURRENT or if (
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    ) {
        PendingIntent.FLAG_MUTABLE
    } else {
        0
    }

    private fun immutableFlags(): Int = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    private fun replyIntent(port: Int): Intent =
        Intent(this, AdbPairingService::class.java)
            .setAction(ACTION_REPLY)
            .putExtra(EXTRA_PORT, port)

    private fun openAppPendingIntent(): PendingIntent {
        val openApp = Intent(this, MainActivity::class.java)
            // Wireless debugging is opened from the app, so its Settings pages live above
            // MainActivity in the same task. CLEAR_TOP returns to the app instead of leaving
            // those pages focused when the user taps a result notification.
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
        return PendingIntent.getActivity(this, REQUEST_OPEN_APP, openApp, immutableFlags())
    }

    private fun stopPendingIntent(): PendingIntent =
        PendingIntent.getService(
            this,
            REQUEST_STOP,
            Intent(this, AdbPairingService::class.java).setAction(ACTION_STOP),
            immutableFlags(),
        )

    private fun retrySearchPendingIntent(): PendingIntent =
        PendingIntent.getForegroundService(this, REQUEST_RETRY, startIntent(this), immutableFlags())

    companion object {
        private const val TAG = "AdbPairingService"
        private const val ACTION_START = "com.eynnzerr.telemetrycleaner.action.ADB_PAIRING_START"
        private const val ACTION_REPLY = "com.eynnzerr.telemetrycleaner.action.ADB_PAIRING_REPLY"
        private const val ACTION_STOP = "com.eynnzerr.telemetrycleaner.action.ADB_PAIRING_STOP"

        /** Notification channel used only by notification-driven pairing. */
        private const val CHANNEL_ID = "adb_pairing"

        /** Replaced in place throughout searching, prompt, pairing, and result. */
        private const val NOTIFICATION_ID = 32

        /** RemoteInput result key for the pairing code; changing it breaks pending replies. */
        private const val EXTRA_CODE = "pairing_code"

        /** Discovery port passed to the reply intent so pairing does not search again. */
        private const val EXTRA_PORT = "pairing_port"
        private const val REQUEST_OPEN_APP = 1
        private const val REQUEST_REPLY = 2
        private const val REQUEST_STOP = 3
        private const val REQUEST_RETRY = 4

        /** How long the foreground service waits for the system pairing dialog to appear. */
        private const val SEARCH_TIMEOUT_MS = 120_000L

        /** Builds the explicit foreground-service intent used to start searching. */
        internal fun startIntent(context: Context): Intent =
            Intent(context, AdbPairingService::class.java).setAction(ACTION_START)

        /** Starts notification-driven pairing from a foreground activity. */
        internal fun start(context: Context): Boolean = try {
            context.startForegroundService(startIntent(context))
            true
        } catch (_: IllegalStateException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
