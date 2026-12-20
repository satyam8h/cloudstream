package com.lagradost.cloudstream3.sandbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings extensions keep inside the sandbox, which live in memory */
class MemoryPreferencesTest {
    @Test
    fun keepsWhatIsSaved() {
        val prefs = MemoryPreferences()
        prefs.edit().putString("domain", "https://example.com").putInt("count", 3)
            .putBoolean("on", true).putStringSet("set", mutableSetOf("a", "b")).apply()
        assertEquals("https://example.com", prefs.getString("domain", null))
        assertEquals(3, prefs.getInt("count", 0))
        assertTrue(prefs.getBoolean("on", false))
        assertEquals(setOf("a", "b"), prefs.getStringSet("set", null))
        assertEquals(4, prefs.all.size)
    }

    @Test
    fun removeAndClear() {
        val prefs = MemoryPreferences()
        prefs.edit().putString("a", "1").putString("b", "2").commit()
        prefs.edit().remove("a").commit()
        assertFalse(prefs.contains("a"))
        assertEquals("2", prefs.getString("b", null))
        prefs.edit().clear().commit()
        assertNull(prefs.getString("b", null))
    }

    @Test
    fun wrongTypeGivesDefault() {
        val prefs = MemoryPreferences()
        prefs.edit().putString("n", "x").commit()
        assertEquals(7, prefs.getInt("n", 7))
    }

    @Test
    fun namedStoresAreShared() {
        SandboxContext.preferences("ext").edit().putLong("t", 5L).commit()
        assertEquals(5L, SandboxContext.preferences("ext").getLong("t", 0L))
    }
}
