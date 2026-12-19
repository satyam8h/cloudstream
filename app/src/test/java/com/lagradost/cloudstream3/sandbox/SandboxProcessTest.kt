package com.lagradost.cloudstream3.sandbox

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SandboxProcessTest {
    @Test
    fun isolatedUidsAreRecognised() {
        assertTrue(SandboxProcess.isIsolatedUid(99_000))
        assertTrue(SandboxProcess.isIsolatedUid(99_123))
        // Second user on the phone (work profile and similar)
        assertTrue(SandboxProcess.isIsolatedUid(1_099_456))
    }

    @Test
    fun normalAppUidsAreNot() {
        assertFalse(SandboxProcess.isIsolatedUid(10_234))
        assertFalse(SandboxProcess.isIsolatedUid(1_010_234))
        assertFalse(SandboxProcess.isIsolatedUid(1000))
    }
}
