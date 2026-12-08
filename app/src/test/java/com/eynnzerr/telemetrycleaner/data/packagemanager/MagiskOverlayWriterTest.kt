package com.eynnzerr.telemetrycleaner.data.packagemanager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression tests for the path resolution that caused a system-wide bootloop. */
class MagiskOverlayWriterTest {

    private val writer = MagiskOverlayWriter { PackageShellResult(0, "") }

    @Test
    fun directoryCodePath_resolvesToAppDirectory() {
        val result = writer.resolve("/system/priv-app/SystemHelper")
        assertTrue(result is OverlayTargetResolution.Allowed)
        val allowed = result as OverlayTargetResolution.Allowed
        assertEquals("system/priv-app/SystemHelper", allowed.appDirectory)
        assertEquals("/system/priv-app/SystemHelper", allowed.apkDirectoryAbsolute)
    }

    @Test
    fun apkFileCodePath_resolvesToParentAppDirectory() {
        val result = writer.resolve("/system/priv-app/Foo/Foo.apk")
        assertTrue(result is OverlayTargetResolution.Allowed)
        assertEquals("system/priv-app/Foo", (result as OverlayTargetResolution.Allowed).appDirectory)
    }

    @Test
    fun flatApkInPrivApp_isRejected_notTreatedAsPrivAppContainer() {
        // The original bug: /system/priv-app/Foo.apk was reduced to "system/priv-app".
        val result = writer.resolve("/system/priv-app/Foo.apk")
        assertTrue(result is OverlayTargetResolution.Rejected)
    }

    @Test
    fun shallowContainer_isRejected() {
        val result = writer.resolve("/system/priv-app")
        assertTrue(result is OverlayTargetResolution.Rejected)
    }

    @Test
    fun dataPartition_isRejectedAsDataPartition() {
        val result = writer.resolve(
            "/data/app/~~nbw-YDf43QqJFfsYlAgyvg==/com.miui.analytics-GVPfzn0svnhmkaGh0EOPIw==/base.apk",
        )
        assertEquals(OverlayTargetResolution.DataPartition, result)
    }

    @Test
    fun dataPartitionCodePathDirectory_isRejected() {
        val result = writer.resolve("/data/app/~~nbw-YDf43QqJFfsYlAgyvg==/com.miui.analytics-abc==")
        assertEquals(OverlayTargetResolution.DataPartition, result)
    }

    @Test
    fun productPartition_resolves() {
        val result = writer.resolve("/product/priv-app/SystemHelper")
        assertTrue(result is OverlayTargetResolution.Allowed)
        assertEquals("product/priv-app/SystemHelper", (result as OverlayTargetResolution.Allowed).appDirectory)
    }

    @Test
    fun systemProductStylePath_resolvesToProduct() {
        val result = writer.resolve("/system/product/priv-app/SystemHelper")
        assertTrue(result is OverlayTargetResolution.Allowed)
        assertEquals("product/priv-app/SystemHelper", (result as OverlayTargetResolution.Allowed).appDirectory)
    }

    @Test
    fun traversalSegments_areRejected() {
        val result = writer.resolve("/system/priv-app/../../etc")
        assertTrue(result is OverlayTargetResolution.Rejected)
    }

    @Test
    fun unsupportedPartition_isRejected() {
        val result = writer.resolve("/cache/app/Foo")
        assertTrue(result is OverlayTargetResolution.Rejected)
    }

    @Test
    fun forbiddenAppDirectoryName_isRejected() {
        val result = writer.resolve("/system/priv-app/priv-app")
        assertTrue(result is OverlayTargetResolution.Rejected)
    }

    @Test
    fun recordedWrongParent_isDetectedAsMismatch() {
        val failingWriter = MagiskOverlayWriter { command ->
            if (command.contains("MODULE_PRESENT")) {
                PackageShellResult(0, "MODULE_PRESENT\n/system/priv-app\n")
            } else {
                PackageShellResult(0, "")
            }
        }
        val inspection = failingWriter.inspect("com.mobiletools.systemhelper", "/system/priv-app/SystemHelper")
        assertTrue(inspection.present)
        assertEquals("/system/priv-app", inspection.recordedPath)
        assertEquals("/system/priv-app/SystemHelper", inspection.expectedPath)
        assertTrue(!inspection.pathMatches)
    }
}
