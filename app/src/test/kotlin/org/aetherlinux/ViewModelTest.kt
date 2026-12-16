package org.aetherlinux

import app.cash.turbine.test
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.aetherlinux.compat.CheckStatus
import org.aetherlinux.compat.CompatibilityChecker
import org.aetherlinux.compat.DeviceFacts
import org.aetherlinux.runtime.api.ProcessResult
import org.aetherlinux.runtime.nativeprobe.PackagingCheck
import org.aetherlinux.runtime.nativeprobe.PackagingVerification
import org.aetherlinux.runtime.nativeprobe.ProbeReport
import org.aetherlinux.runtime.nativeprobe.ProbeRun
import org.aetherlinux.ui.compat.CompatibilityViewModel
import org.aetherlinux.ui.runtime.RuntimePrototypeViewModel
import org.aetherlinux.ui.runtime.toShareText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()

    private val facts = DeviceFacts(
        sdkInt = 36, release = "16", manufacturer = "Test", model = "Tablet",
        supportedAbis = listOf("arm64-v8a"), pageSizeBytes = 4096, totalRamBytes = 16L shl 30,
        availableStorageBytes = 100L shl 30, developerOptionsEnabled = true, ignoringBatteryOptimizations = true,
    )
    private val run = ProbeRun(
        PackagingVerification(File("/lib/libaetherprobe.so"), listOf(PackagingCheck("present", true, "ok"))),
        ProcessResult(0, emptyList(), emptyList(), 3, false),
        ProcessResult(0, listOf("arch=aarch64"), emptyList(), 40, false),
        ProbeReport.parse(listOf("arch=aarch64", "wx_mmap_exec_writable=ok", "wx_execve_writable=denied", "ptrace_syscall_trace=ok")),
    )

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun compatibilityViewModelProducesReport() = runTest(dispatcher) {
        val vm = CompatibilityViewModel(CompatibilityChecker({ facts }, { run }))
        vm.state.test {
            assertFalse(awaitItem().running)
            vm.runCheck()
            val result = expectMostRecentItem()
            assertFalse(result.running)
            assertNotNull(result.report)
            assertEquals(CheckStatus.WARN, result.report!!.overall) // Kindprozess-Hinweis
        }
    }

    @Test
    fun compatibilityViewModelReportsErrors() = runTest(dispatcher) {
        val vm = CompatibilityViewModel(CompatibilityChecker({ error("boom") }, { run }))
        vm.runCheck()
        assertEquals("boom", vm.state.value.error)
        assertFalse(vm.state.value.running)
    }

    @Test
    fun runtimeViewModelRunsProbe() = runTest(dispatcher) {
        val vm = RuntimePrototypeViewModel { run }
        vm.execute()
        val state = vm.state.value
        assertTrue(state.run!!.executionWorks)
        assertTrue(state.run.toShareText().contains("arch=aarch64"))
    }
}
