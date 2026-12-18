package com.loghub.suite.installer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PackageInstallManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun pruneStaleCachedApksDeletesFilesOlderThan24HoursAndPreservesFreshAndExcluded() {
        val dir = tempFolder.newFolder("apks")
        val nowMs = 1_800_000_000_000L
        val hourMs = 60L * 60L * 1000L

        val staleApk = File(dir, "voltlog-v1.0.0.apk").apply {
            writeText("stale-apk")
            setLastModified(nowMs - 25L * hourMs)
        }
        val stalePart = File(dir, "macrolog-v1.0.0.apk.part").apply {
            writeText("stale-part")
            setLastModified(nowMs - 48L * hourMs)
        }
        val exactBoundaryApk = File(dir, "vitallog-v1.0.0.apk").apply {
            writeText("boundary")
            setLastModified(nowMs - 24L * hourMs)
        }
        val freshApk = File(dir, "gridlog-v1.0.0.apk").apply {
            writeText("fresh")
            setLastModified(nowMs - 2L * hourMs)
        }
        val excludedStaleApk = File(dir, "active-retry.apk").apply {
            writeText("excluded")
            setLastModified(nowMs - 30L * hourMs)
        }
        val nestedDir = File(dir, "subdir").apply { mkdirs() }

        val deletedCount = PackageInstallManager.pruneStaleCachedApksIn(
            dir = dir,
            nowMs = nowMs,
            maxAgeMs = PackageInstallManager.STALE_APK_MAX_AGE_MS,
            excludeFile = excludedStaleApk
        )

        assertEquals(2, deletedCount)
        assertFalse(staleApk.exists())
        assertFalse(stalePart.exists())
        assertTrue(exactBoundaryApk.exists())
        assertTrue(freshApk.exists())
        assertTrue(excludedStaleApk.exists())
        assertTrue(nestedDir.exists())
    }

    @Test
    fun pruneStaleCachedApksHandlesMissingDirectorySafely() {
        val missingDir = File(tempFolder.root, "does-not-exist")
        val deleted = PackageInstallManager.pruneStaleCachedApksIn(missingDir)
        assertEquals(0, deleted)
    }
}
