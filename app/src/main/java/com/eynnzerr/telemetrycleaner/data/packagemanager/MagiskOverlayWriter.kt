package com.eynnzerr.telemetrycleaner.data.packagemanager

/**
 * Outcome of inspecting a Magisk overlay for one package.
 *
 * @property present Whether a module directory for this package exists.
 * @property recordedPath The app directory recorded when the module was written.
 * @property expectedPath The APK directory that should be hidden, derived from the live code path.
 * @property pathMatches Whether [recordedPath] equals [expectedPath]. False with both non-null means
 *   the module was written against a wrong directory (the bootloop scenario).
 * @property apkStillExists Whether the real APK directory is still visible under root. True after
 *   a reboot means the overlay did not take effect.
 * @property multipleLocations Other APK directories found for the same package.
 * @property detail Diagnostics suitable for logs and result screens.
 */
internal data class MagiskOverlayInspection(
    val present: Boolean,
    val modulePath: String? = null,
    val recordedPath: String? = null,
    val expectedPath: String? = null,
    val pathMatches: Boolean = true,
    val apkStillExists: Boolean = false,
    val multipleLocations: List<String> = emptyList(),
    val detail: String = "",
    /** Whether Magisk's disable flag is present (mount cancelled). */
    val disabled: Boolean = false,
)

/** Result of one Magisk overlay module operation. */
internal data class MagiskOverlayResult(
    val submitted: Boolean,
    val moduleId: String,
    val detail: String,
)

/**
 * Result of resolving an APK code path into a safe Magisk overlay target.
 *
 * [appDirectory] is the directory that owns the APK (for example `system/priv-app/SystemHelper`).
 * It is always at least three segments deep so a container such as `priv-app` can never be the
 * replacement target.
 */
internal sealed interface OverlayTargetResolution {
    data class Allowed(
        val appDirectory: String,
        val apkDirectoryAbsolute: String,
    ) : OverlayTargetResolution

    /** The path belongs to a writable data partition; Magisk system overlay is the wrong tool. */
    data object DataPartition : OverlayTargetResolution

    /** The path is malformed, too shallow, or outside the supported read-only partitions. */
    data class Rejected(val reason: String) : OverlayTargetResolution
}

/**
 * Writes and removes per-package Magisk modules that hide a system APK through a directory-level
 * `.replace` marker. Every path is validated before any shell command is generated.
 */
internal class MagiskOverlayWriter(
    private val runShell: (String) -> PackageShellResult,
) {
    /** Resolves a live `codePath` into an overlay target without touching the filesystem. */
    fun resolve(codePath: String?): OverlayTargetResolution {
        if (codePath.isNullOrBlank()) return OverlayTargetResolution.Rejected("Missing APK path")
        val raw = codePath.substringBefore(';').trim().trimStart('/')
        if (raw.isBlank()) return OverlayTargetResolution.Rejected("Empty APK path")
        val segments = raw.split('/').filter { it.isNotBlank() }
        if (segments.any { it == "." || it == ".." }) return OverlayTargetResolution.Rejected("Traversal segment")

        val partition: String
        val rest: List<String>
        when {
            segments[0] == "data" || segments[0] == "sdcard" ->
                return OverlayTargetResolution.DataPartition
            segments[0] in READ_ONLY_PARTITIONS -> {
                partition = segments[0]
                rest = segments.drop(1)
            }
            segments.size >= 2 && segments[1] in READ_ONLY_PARTITIONS -> {
                // Some ROMs report /system/product/... style paths.
                partition = segments[1]
                rest = segments.drop(2)
            }
            else -> return OverlayTargetResolution.Rejected("Unsupported partition: ${segments[0]}")
        }
        if (rest.isEmpty()) return OverlayTargetResolution.Rejected("Missing system path")

        // codePath can be a directory (/system/priv-app/Foo) or an APK file
        // (/system/priv-app/Foo/Foo.apk). Normalise both to the owning app directory.
        val appSegments = if (rest.last().endsWith(".apk", ignoreCase = true)) {
            if (rest.size < 2) return OverlayTargetResolution.Rejected("APK lacks owning directory")
            rest.dropLast(1)
        } else {
            rest
        }
        if (appSegments.size < 2) {
            return OverlayTargetResolution.Rejected("Directory too shallow: ${appSegments.joinToString("/")}")
        }
        val container = appSegments.first()
        if (container !in APP_CONTAINERS) {
            return OverlayTargetResolution.Rejected("Unsupported container: $container")
        }
        // The last segment is the app directory itself; it must be a real app name,
        // never a generic container such as "priv-app" (the bootloop scenario).
        val appName = appSegments.last()
        if (appName in FORBIDDEN_DIRECTORY_NAMES) {
            return OverlayTargetResolution.Rejected("Forbidden app directory name: $appName")
        }
        val appDirectory = buildString {
            append(partition)
            appSegments.forEach { append('/').append(it) }
        }
        return OverlayTargetResolution.Allowed(appDirectory, "/$appDirectory")
    }

    /** Freezes [packageName] by placing a `.replace` marker in its exact app directory. */
    fun freeze(packageName: String, codePath: String?): MagiskOverlayResult {
        val moduleId = moduleId(packageName)
        val appDirectory = when (val target = resolve(codePath)) {
            is OverlayTargetResolution.Allowed -> target.appDirectory
            OverlayTargetResolution.DataPartition ->
                return MagiskOverlayResult(false, moduleId, "DATA_PARTITION_REJECTED $packageName")
            is OverlayTargetResolution.Rejected ->
                return MagiskOverlayResult(false, moduleId, "PATH_REJECTED $packageName ${target.reason}")
        }
        val moduleDir = "$MODULES_ROOT/$moduleId"
        val script = buildString {
            appendLine("set -e")
            // Remove any existing module first (including disable/pending_removal/cancel_btime
            // markers). Re-mounting from the main list always starts from a clean slate.
            appendLine("rm -rf '$moduleDir'")
            appendLine("mkdir -p '$moduleDir/$appDirectory'")
            appendLine("printf '%s\\n' '$PROP_HEADER' > '$moduleDir/module.prop'")
            appendLine("printf '%s\\n' 'id=$moduleId' >> '$moduleDir/module.prop'")
            appendLine("printf '%s\\n' 'name=TelemetryCleaner: $packageName' >> '$moduleDir/module.prop'")
            appendLine("printf '%s\\n' 'version=v2.0' >> '$moduleDir/module.prop'")
            appendLine("printf '%s\\n' 'versionCode=2' >> '$moduleDir/module.prop'")
            appendLine("printf '%s\\n' 'author=TelemetryCleaner' >> '$moduleDir/module.prop'")
            appendLine("printf '%s\\n' 'description=Magisk overlay freeze for $packageName' >> '$moduleDir/module.prop'")
            appendLine("printf '%s\\n' 'minMagisk=25100' >> '$moduleDir/module.prop'")
            appendLine("printf '%s\\n' '$appDirectory' > '$moduleDir/target.path'")
            appendLine("printf '%s\\n' '$packageName' > '$moduleDir/target.package'")
            appendLine(": > '$moduleDir/$appDirectory/.replace'")
            appendLine("printf '%s\\n' 'rm -rf /data/system/package_cache/*' > '$moduleDir/uninstall.sh'")
            appendLine("chmod 0755 '$moduleDir/uninstall.sh'")
            appendLine("echo MAGISK_FREEZE_OK")
        }
        val result = runShell(script)
        val ok = result.exitCode == 0 && result.output.contains("MAGISK_FREEZE_OK")
        return MagiskOverlayResult(
            submitted = ok,
            moduleId = moduleId,
            detail = if (ok) "MAGISK_FREEZE_OK $packageName -> /$appDirectory/.replace"
            else "MAGISK_FREEZE_FAILED $packageName exit=${result.exitCode} ${result.output.take(400)}",
        )
    }

    /** Restores a package by removing its overlay module and clearing the package cache. */
    fun restore(packageName: String): MagiskOverlayResult {
        val moduleId = moduleId(packageName)
        val script = buildString {
            appendLine("set -e")
            appendLine("rm -rf '$MODULES_ROOT/$moduleId'")
            appendLine("rm -rf /data/system/package_cache/*")
            appendLine("echo MAGISK_RESTORE_OK")
        }
        val result = runShell(script)
        val ok = result.exitCode == 0 && result.output.contains("MAGISK_RESTORE_OK")
        return MagiskOverlayResult(
            submitted = ok,
            moduleId = moduleId,
            detail = if (ok) "MAGISK_RESTORE_OK $packageName"
            else "MAGISK_RESTORE_FAILED $packageName exit=${result.exitCode} ${result.output.take(400)}",
        )
    }

    /**
     * Inspects the real filesystem state. A successful module write alone never proves the
     * overlay took effect, so this checks recorded path, live path and actual APK presence.
     */
    fun inspect(packageName: String, liveCodePath: String?): MagiskOverlayInspection {
        val moduleId = moduleId(packageName)
        val moduleDir = "$MODULES_ROOT/$moduleId"
        val script = buildString {
            appendLine("if [ -d '$moduleDir' ]; then echo MODULE_PRESENT; fi")
            appendLine("if [ -f '$moduleDir/disable' ]; then echo MODULE_DISABLED; fi")
            appendLine("if [ -f '$moduleDir/target.path' ]; then")
            appendLine("  echo TARGET_BEGIN")
            appendLine("  cat '$moduleDir/target.path'")
            appendLine("  echo TARGET_END")
            appendLine("fi")
        }
        val output = runShell(script).output
        if (!output.contains("MODULE_PRESENT")) {
            return MagiskOverlayInspection(present = false, detail = "No module for $packageName")
        }
        val disabled = output.contains("MODULE_DISABLED")
        // target.path is written as a module-relative path (system/priv-app/Foo).
        // Read it between markers and normalise to an absolute path for format comparison.
        val recordedRaw = output.lineSequence()
            .dropWhile { it.trim() != "TARGET_BEGIN" }
            .drop(1)
            .takeWhile { it.trim() != "TARGET_END" }
            .map(String::trim)
            .firstOrNull { it.isNotEmpty() }
        val recordedPath = recordedRaw?.let { normalizeToAbsolute(it) }
        val expectedPath = when (val resolution = resolve(liveCodePath)) {
            is OverlayTargetResolution.Allowed -> resolution.apkDirectoryAbsolute
            else -> null
        }
        // Custom test packages have no live codePath (hidden from PMS). For those, validate the
        // recorded path's own format instead of comparing against a missing expected path.
        val hasLiveCodePath = liveCodePath != null
        // Path anomaly is a pure format comparison; it never depends on APK presence.
        val pathMatches = recordedPath != null && (
            recordedPath == expectedPath ||
                (!hasLiveCodePath && resolve(recordedPath) is OverlayTargetResolution.Allowed)
            )
        // A Magisk .replace leaves an empty directory in place, so checking the directory itself
        // is always true. Check for an actual .apk file inside it instead.
        // Custom packages have no expectedPath; fall back to the recorded path so APK presence
        // (and thus reboot vs pending-reboot state) is still judged correctly.
        val apkCheckPath = expectedPath ?: recordedPath
        val apkStillExists = if (apkCheckPath != null) {
            runShell("find '$apkCheckPath' -maxdepth 1 -name '*.apk' 2>/dev/null | grep -q . && echo APK_PRESENT")
                .output.contains("APK_PRESENT")
        } else {
            false
        }
        val multipleLocations = findOtherLocations(packageName, expectedPath)
        val detail = buildString {
            append("module=$moduleDir; recordedRaw=$recordedRaw; recorded=$recordedPath; expected=$expectedPath; ")
            append("apkStillExists=$apkStillExists; multiple=${multipleLocations.size}")
        }
        return MagiskOverlayInspection(
            present = true,
            modulePath = moduleDir,
            recordedPath = recordedPath,
            expectedPath = expectedPath,
            pathMatches = pathMatches,
            apkStillExists = apkStillExists,
            multipleLocations = multipleLocations,
            detail = detail,
            disabled = disabled,
        )
    }

    /** Normalises either `system/priv-app/Foo` or `/system/priv-app/Foo` to an absolute path. */
    private fun normalizeToAbsolute(path: String): String {
        val trimmed = path.trim().trimStart('/')
        return "/$trimmed"
    }

    /** Lists overlay module ids present under /data/adb/modules. */
    fun listModuleIds(): List<String> {
        val script = buildString {
            appendLine("for d in $MODULES_ROOT/${MODULE_ID_PREFIX}*; do")
            appendLine("  [ -d \"\$d\" ] || continue")
            appendLine("  basename \"\$d\"")
            appendLine("done")
        }
        return runShell(script).output.lineSequence()
            .map(String::trim)
            .filter { it.startsWith(MODULE_ID_PREFIX) }
            .distinct()
            .toList()
    }

    /** Reads the recorded target path from a module, normalised to absolute. */
    fun readRecordedPath(moduleId: String): String? {
        val result = runShell("cat '$MODULES_ROOT/$moduleId/target.path' 2>/dev/null")
        return result.output.lineSequence().map(String::trim).firstOrNull { it.isNotEmpty() }
            ?.let(::normalizeToAbsolute)
    }

    /** Reads the package name recorded in a module, or null for legacy modules. */
    fun readPackageName(moduleId: String): String? {
        val result = runShell("cat '$MODULES_ROOT/$moduleId/target.package' 2>/dev/null")
        return result.output.lineSequence().map(String::trim).firstOrNull { it.isNotEmpty() }
    }

    /** Removes one overlay module by id. */
    fun removeModule(moduleId: String): Boolean {
        val script = buildString {
            appendLine("set -e")
            appendLine("rm -rf '$MODULES_ROOT/$moduleId'")
            appendLine("rm -rf /data/system/package_cache/*")
            appendLine("echo MAGISK_REMOVE_OK")
        }
        return runShell(script).output.contains("MAGISK_REMOVE_OK")
    }

    /** Reads both disable and pending-removal flags for a module in one shell call. */
    fun readFlags(moduleId: String): Pair<Boolean, Boolean> {
        val script = buildString {
            appendLine("if [ -f '$MODULES_ROOT/$moduleId/disable' ]; then echo DISABLED; fi")
            appendLine("if [ -f '$MODULES_ROOT/$moduleId/pending_removal' ]; then echo PENDING_REMOVAL; fi")
        }
        val output = runShell(script).output
        return output.contains("DISABLED") to output.contains("PENDING_REMOVAL")
    }

    /**
     * Cancels the mount without deleting the module: creates Magisk's `disable` flag and a
     * `pending_removal` marker so the app can delete the module on its next launch after reboot.
     */
    fun cancelMount(moduleId: String): Boolean {
        val script = buildString {
            appendLine("set -e")
            appendLine(": > '$MODULES_ROOT/$moduleId/disable'")
            appendLine(": > '$MODULES_ROOT/$moduleId/pending_removal'")
            appendLine("grep '^btime' /proc/stat | awk '{print \$2}' > '$MODULES_ROOT/$moduleId/cancel_btime'")
            appendLine("echo MAGISK_CANCEL_OK")
        }
        return runShell(script).output.contains("MAGISK_CANCEL_OK")
    }

    /** Reads the boot time recorded when the mount was cancelled. */
    fun readCancelBootTime(moduleId: String): Long? {
        val result = runShell("cat '$MODULES_ROOT/$moduleId/cancel_btime' 2>/dev/null")
        return result.output.lineSequence().map(String::trim).firstOrNull { it.isNotEmpty() }?.toLongOrNull()
    }

    /** Re-enables a cancelled mount by removing both flags; no reboot needed if not rebooted yet. */
    fun remount(moduleId: String): Boolean {
        val script = buildString {
            appendLine("set -e")
            appendLine("rm -f '$MODULES_ROOT/$moduleId/disable'")
            appendLine("rm -f '$MODULES_ROOT/$moduleId/pending_removal'")
            appendLine("rm -f '$MODULES_ROOT/$moduleId/cancel_btime'")
            appendLine("echo MAGISK_REMOUNT_OK")
        }
        return runShell(script).output.contains("MAGISK_REMOUNT_OK")
    }

    /** Looks for additional APK directories of the same package outside the expected path. */
    private fun findOtherLocations(packageName: String, expectedPath: String?): List<String> {
        val script = buildString {
            appendLine("for d in /system/app /system/priv-app /system_ext/app /system_ext/priv-app /product/app /product/priv-app /vendor/app /odm/app; do")
            appendLine("  [ -d \"\$d\" ] || continue")
            appendLine("  find \"\$d\" -maxdepth 1 -type d -iname '*$packageName*' 2>/dev/null")
            appendLine("done")
        }
        return runShell(script).output.lineSequence()
            .map(String::trim)
            .filter { it.startsWith("/") && it != expectedPath }
            .distinct()
            .toList()
    }

    companion object {
        private const val MODULES_ROOT = "/data/adb/modules"
        private const val MODULE_ID_PREFIX = "tc_overlay_"
        private const val PROP_HEADER = "# TelemetryCleaner Magisk overlay"

        private val READ_ONLY_PARTITIONS = setOf("system", "product", "system_ext", "vendor", "odm", "oem")
        private val APP_CONTAINERS = setOf("app", "priv-app", "framework", "overlay")
        private val FORBIDDEN_DIRECTORY_NAMES = setOf("app", "priv-app", "framework", "overlay", "system")

        internal fun moduleId(packageName: String): String =
            MODULE_ID_PREFIX + packageName.replace(Regex("[^A-Za-z0-9_]"), "_")
    }
}
