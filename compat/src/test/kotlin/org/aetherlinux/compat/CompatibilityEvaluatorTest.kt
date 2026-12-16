package org.aetherlinux.compat

import java.io.File
import org.aetherlinux.core.ByteSize
import org.aetherlinux.runtime.api.ProcessResult
import org.aetherlinux.runtime.nativeprobe.PackagingCheck
import org.aetherlinux.runtime.nativeprobe.PackagingVerification
import org.aetherlinux.runtime.nativeprobe.ProbeReport
import org.aetherlinux.runtime.nativeprobe.ProbeRun
import org.junit.Assert.assertEquals
import org.junit.Test

class CompatibilityEvaluatorTest {
    /** Erwartetes Profil des Alexa Tablet 12 Pro (Annahmen aus FEASIBILITY.md). */
    private val alexaTablet = DeviceFacts(
        sdkInt = 36, release = "16", manufacturer = "Amazon", model = "Alexa Tablet 12 Pro",
        supportedAbis = listOf("arm64-v8a"), pageSizeBytes = 4096,
        totalRamBytes = 16 * ByteSize.GIB, availableStorageBytes = 200 * ByteSize.GIB,
        developerOptionsEnabled = false, ignoringBatteryOptimizations = false,
    )

    private fun ok(ms: Long = 5) = ProcessResult(0, emptyList(), emptyList(), ms, false)

    private val goodProbe = ProbeRun(
        packaging = PackagingVerification(File("/lib/libaetherprobe.so"), listOf(PackagingCheck("present", true, ""))),
        noopExecution = ok(),
        probeExecution = ok(),
        report = ProbeReport.parse(
            listOf(
                "wx_execve_writable=denied errno=13(Permission denied)",
                "wx_mmap_exec_writable=ok",
                "ptrace_syscall_trace=ok syscall_stops=5",
                "syscall_shmget=blocked SIGSYS(seccomp)",
                "fs_hardlink=denied errno=13",
            ),
        ),
    )

    private fun CompatibilityReport.status(id: CheckId) = checks.first { it.id == id }.status

    @Test
    fun targetDeviceWithExpectedPolicyIsUsableWithWarnings() {
        val report = CompatibilityEvaluator.evaluate(alexaTablet, goodProbe)
        assertEquals(CheckStatus.PASS, report.status(CheckId.ANDROID_VERSION))
        assertEquals(CheckStatus.PASS, report.status(CheckId.WX_POLICY))
        assertEquals(CheckStatus.PASS, report.status(CheckId.PTRACE))
        assertEquals(CheckStatus.INFO, report.status(CheckId.SECCOMP))
        assertEquals(CheckStatus.WARN, report.status(CheckId.CHILD_PROCESS_LIMIT))
        assertEquals(CheckStatus.WARN, report.overall)
    }

    @Test
    fun missingArm64Fails() {
        val report = CompatibilityEvaluator.evaluate(alexaTablet.copy(supportedAbis = listOf("x86_64")), goodProbe)
        assertEquals(CheckStatus.FAIL, report.status(CheckId.ABI))
        assertEquals(CheckStatus.FAIL, report.overall)
    }

    @Test
    fun deniedMmapExecIsFatal() {
        val probe = goodProbe.copy(report = ProbeReport.parse(listOf("wx_mmap_exec_writable=denied errno=13", "ptrace_syscall_trace=ok")))
        assertEquals(CheckStatus.FAIL, CompatibilityEvaluator.evaluate(alexaTablet, probe).status(CheckId.WX_POLICY))
    }

    @Test
    fun failedExecutionIsFatal() {
        val probe = goodProbe.copy(
            noopExecution = ProcessResult(null, emptyList(), emptyList(), 1, false, "error=13, Permission denied"),
            report = null,
        )
        val report = CompatibilityEvaluator.evaluate(alexaTablet, probe)
        assertEquals(CheckStatus.FAIL, report.status(CheckId.NATIVE_EXECUTION))
    }

    @Test
    fun olderAndroidWarns() {
        val report = CompatibilityEvaluator.evaluate(alexaTablet.copy(sdkInt = 34, release = "14"), null)
        assertEquals(CheckStatus.WARN, report.status(CheckId.ANDROID_VERSION))
        assertEquals(CheckStatus.INFO, report.status(CheckId.NATIVE_EXECUTION))
    }

    @Test
    fun lowResourcesAreGraded() {
        val report = CompatibilityEvaluator.evaluate(
            alexaTablet.copy(totalRamBytes = 2 * ByteSize.GIB, availableStorageBytes = 4 * ByteSize.GIB),
            goodProbe,
        )
        assertEquals(CheckStatus.FAIL, report.status(CheckId.MEMORY))
        assertEquals(CheckStatus.WARN, report.status(CheckId.STORAGE))
    }
}
