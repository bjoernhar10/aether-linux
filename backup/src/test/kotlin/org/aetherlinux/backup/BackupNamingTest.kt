package org.aetherlinux.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupNamingTest {
    @Test
    fun fileNameIsUtcAndSortable() {
        // 2026-12-16T12:00:00Z
        assertEquals("arch-20261216-120000.aether-backup.tar.zst", BackupNaming.fileName("arch", 1_797_422_400_000L))
    }

    @Test
    fun recognisesBackupFiles() {
        assertTrue(BackupNaming.isBackupFile("x.aether-backup.tar.zst"))
        assertFalse(BackupNaming.isBackupFile("x.tar.zst"))
    }
}
