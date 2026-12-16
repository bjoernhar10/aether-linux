package org.aetherlinux.runtime.nativeprobe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeReportTest {
    private val sample = """
        # aether-probe v0.1
        arch=aarch64
        page_size=16384
        wx_execve_writable=denied errno=13(Permission denied)
        wx_mmap_exec_writable=ok
        ptrace_syscall_trace=ok syscall_stops=5
        syscall_clone3=blocked SIGSYS(seccomp)
        syscall_rseq=enosys
        syscall_shmget=blocked SIGSYS(seccomp)
        garbage line
        # done
    """.trimIndent().lines()

    @Test
    fun parsesValuesAndDetails() {
        val r = ProbeReport.parse(sample)
        assertEquals("v0.1", r.version)
        assertEquals("aarch64", r.valueOf("arch"))
        assertEquals(16384L, r.pageSize)
        assertEquals("errno=13(Permission denied)", r["wx_execve_writable"]!!.detail)
        assertTrue(r.isOk("wx_mmap_exec_writable"))
        assertFalse(r.isOk("wx_execve_writable"))
        assertEquals(listOf("clone3", "shmget"), r.seccompBlockedSyscalls)
    }
}
