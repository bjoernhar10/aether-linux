package org.aetherlinux.instance

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.aetherlinux.core.DispatcherProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileInstanceRepositoryTest {
    private val dir: File = Files.createTempDirectory("instances").toFile()
    private val file = File(dir, "instances.json")
    private val testDispatcher = StandardTestDispatcher()
    private val dispatchers = object : DispatcherProvider {
        override val io: CoroutineDispatcher = testDispatcher
        override val default: CoroutineDispatcher = testDispatcher
    }

    private fun repo() = FileInstanceRepository(file, dispatchers, clock = { 1_000L })

    @After
    fun cleanup() {
        dir.deleteRecursively()
    }

    @Test
    fun createPersistAndReload() = runTest(testDispatcher) {
        val repo = repo()
        val a = repo.create("Arch Linux", "archlinuxarm-aarch64")
        val b = repo.create("Arch Linux", "archlinuxarm-aarch64")
        assertEquals("arch-linux", a.id)
        assertEquals("arch-linux-2", b.id)
        repo.updateState(a.id, InstanceState.READY)

        val reloaded = repo()
        reloaded.load()
        assertEquals(listOf(a.copy(state = InstanceState.READY), b), reloaded.instances.value)
        assertFalse("temp file must not remain", File(dir, "instances.json.tmp").exists())
    }

    @Test
    fun removeDeletesEntry() = runTest(testDispatcher) {
        val repo = repo()
        val a = repo.create("Test", "src")
        repo.remove(a.id)
        assertTrue(repo.instances.value.isEmpty())
    }

    @Test(expected = IOException::class)
    fun corruptFileIsReported() {
        file.writeText("{ not json")
        TestScope(testDispatcher).runTest { repo().load() }
    }

    @Test
    fun deriveIdSanitizes() {
        assertEquals("mein-arch-2026", Instance.deriveId("  Mein Arch!! 2026 ", emptySet()))
        assertEquals("instance", Instance.deriveId("!!!", emptySet()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsPathLikeIds() {
        Instance("../x", "x", "src", 0)
    }
}
