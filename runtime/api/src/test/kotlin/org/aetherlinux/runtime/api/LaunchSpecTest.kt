package org.aetherlinux.runtime.api

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class LaunchSpecTest {
    @Test
    fun buildsCommandLine() {
        val spec = LaunchSpec(File("/bin/echo"), listOf("a", "b"))
        assertEquals(listOf("/bin/echo", "a", "b"), spec.commandLine)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsRelativeExecutable() {
        LaunchSpec(File("echo"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInvalidEnvironmentKey() {
        LaunchSpec(File("/bin/echo"), environment = mapOf("A=B" to "x"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun guestCommandRequiresArgv() {
        GuestCommand(emptyList())
    }
}
