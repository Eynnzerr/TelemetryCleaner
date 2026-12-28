package com.eynnzerr.telemetrycleaner.data.packagemanager.adb

import android.util.Log
import com.eynnzerr.telemetrycleaner.data.packagemanager.PackageExecutor
import com.eynnzerr.telemetrycleaner.data.packagemanager.PackageShellResult
import java.util.Locale

/**
 * Runs package commands through authenticated ADB shells.
 *
 * Each command uses its own authenticated connection. adbd's per-transport stream table
 * retains closed streams for a short time, and reusing one transport can let a late stream
 * close race the next request.
 */
internal class AdbShellExecutor(private val connect: () -> AdbClient) : PackageExecutor {
    private val lock = Any()

    override fun execute(args: List<String>): PackageShellResult =
        runCommand("/system/bin/cmd package " + args.joinToString(" ", transform = ::quoteShellArgument))

    override fun dump(vararg args: String): PackageShellResult =
        runCommand("/system/bin/dumpsys -t $DUMP_TIMEOUT_SECONDS package " +
            args.joinToString(" ", transform = ::quoteShellArgument))

    override fun shell(command: String): PackageShellResult = rawShell(command)

    /** Mirrors the Shizuku diagnostic: bounded system-UID log lines for a failed change. */
    override fun systemLog(packageName: String, startedAt: Long): String? {
        val since = String.format(Locale.ROOT, "%d.%03d", startedAt / 1_000, startedAt % 1_000)
        val exactPackage = packageName.replace(".", "\\.")
        val filter = "(^|[^a-zA-Z0-9_.])$exactPackage($|[^a-zA-Z0-9_.])|User is restricted: no_uninstall_apps"
        val result = rawShell(
            "/system/bin/logcat -b system -b main --uid=1000 -d -T $since" +
                " -v threadtime -m 24 -e " + quoteShellArgument(filter),
        )
        if (result.exitCode != 0) return "System log unavailable"
        val logs = result.output.lineSequence()
            .filterNot { it.startsWith("---------") }
            .take(24)
            .joinToString("\n") { it.take(500) }
        return logs.ifBlank { "No matching entries" }
    }

    /** Executes a raw shell command for connection probing. */
    fun rawShell(command: String): PackageShellResult = synchronized(lock) {
        var client: AdbClient? = null
        try {
            client = connect()
            val result = client.shellV2(command)
            if (result.exitCode != 0) {
                Log.w(TAG, "shell exit=${result.exitCode}: ${result.output.take(300)}")
            }
            PackageShellResult(result.exitCode, result.output)
        } catch (failure: Exception) {
            Log.w(TAG, "shell failed: ${failure.message ?: failure.javaClass.simpleName}")
            PackageShellResult(-1, "ADB shell failed: ${failure.message ?: failure.javaClass.simpleName}")
        } finally {
            runCatching { client?.close() }
        }
    }

    /** Returns whether a fresh shell transport still answers a trivial command. */
    fun ping(): Boolean = rawShell("echo ok").let { it.exitCode == 0 && it.output.trim() == "ok" }

    private fun runCommand(command: String): PackageShellResult = rawShell(command)

    /**
     * Leaves ordinary flags and package names untouched. Values on this path are validated
     * package identifiers, numeric user IDs, and fixed dumpsys arguments, which need no quoting.
     */
    private fun quoteShellArgument(argument: String): String =
        if (argument.matches(SAFE_ARGUMENT)) argument
        else "'" + argument.replace("'", "'\\''") + "'"

    private companion object {
        const val TAG = "AdbShellExecutor"
        const val DUMP_TIMEOUT_SECONDS = "12"
        val SAFE_ARGUMENT = Regex("""[A-Za-z0-9_./:=,@+-]+""")
    }
}
