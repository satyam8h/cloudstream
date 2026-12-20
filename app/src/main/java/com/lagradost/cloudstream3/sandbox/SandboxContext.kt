package com.lagradost.cloudstream3.sandbox

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.util.concurrent.ConcurrentHashMap

/**
 * Sandbox side. The context extensions get inside the sandbox.
 *
 * Android can't open settings files in an isolated process (it crashes inside the system), so
 * extensions that keep small values, such as a site's newest address or a token, failed there
 * and found fewer links. Here they get settings kept in memory instead: they work while the
 * sandbox runs, start empty, and never touch the app's real settings.
 */
class SandboxContext(base: Context) : ContextWrapper(base) {
    companion object {
        private val stores = ConcurrentHashMap<String, MemoryPreferences>()

        fun preferences(name: String?): SharedPreferences =
            stores.getOrPut(name ?: "default") { MemoryPreferences() }
    }

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = preferences(name)

    override fun deleteSharedPreferences(name: String?): Boolean {
        stores.remove(name ?: "default")
        return true
    }

    override fun getApplicationContext(): Context = this
}

/** SharedPreferences kept in memory, for the sandbox */
class MemoryPreferences : SharedPreferences {
    private val values = HashMap<String, Any?>()
    private val listeners = java.util.Collections.newSetFromMap(
        java.util.WeakHashMap<SharedPreferences.OnSharedPreferenceChangeListener, Boolean>()
    )

    @Suppress("UNCHECKED_CAST")
    private fun <T> read(key: String?, default: T): T = synchronized(values) {
        if (key == null || !values.containsKey(key)) default else (values[key] as? T) ?: default
    }

    override fun getAll(): MutableMap<String, *> = synchronized(values) { HashMap(values) }
    override fun getString(key: String?, defValue: String?): String? = read(key, defValue)

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        synchronized(values) {
            (values[key] as? Set<String>)?.toMutableSet() ?: defValues
        }

    override fun getInt(key: String?, defValue: Int): Int = read(key, defValue)
    override fun getLong(key: String?, defValue: Long): Long = read(key, defValue)
    override fun getFloat(key: String?, defValue: Float): Float = read(key, defValue)
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = read(key, defValue)
    override fun contains(key: String?): Boolean = synchronized(values) { values.containsKey(key) }
    override fun edit(): SharedPreferences.Editor = MemoryEditor()

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        if (listener != null) synchronized(listeners) { listeners.add(listener) }
    }

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        if (listener != null) synchronized(listeners) { listeners.remove(listener) }
    }

    private inner class MemoryEditor : SharedPreferences.Editor {
        private val changes = HashMap<String, Any?>()
        private val removed = HashSet<String>()
        private var clear = false

        private fun put(key: String, value: Any?): SharedPreferences.Editor {
            changes[key] = value
            return this
        }

        override fun putString(key: String, value: String?) = put(key, value)
        override fun putStringSet(key: String, values: MutableSet<String>?) = put(key, values?.toSet())
        override fun putInt(key: String, value: Int) = put(key, value)
        override fun putLong(key: String, value: Long) = put(key, value)
        override fun putFloat(key: String, value: Float) = put(key, value)
        override fun putBoolean(key: String, value: Boolean) = put(key, value)

        override fun remove(key: String): SharedPreferences.Editor {
            removed.add(key)
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            clear = true
            return this
        }

        override fun commit(): Boolean {
            val touched = mutableListOf<String>()
            synchronized(values) {
                if (clear) {
                    touched.addAll(values.keys)
                    values.clear()
                }
                for (key in removed) {
                    if (values.containsKey(key)) touched.add(key)
                    values.remove(key)
                }
                for ((key, value) in changes) {
                    if (value == null) values.remove(key) else values[key] = value
                    touched.add(key)
                }
            }
            val current = synchronized(listeners) { listeners.toList() }
            for (key in touched.distinct()) current.forEach { it.onSharedPreferenceChanged(this@MemoryPreferences, key) }
            return true
        }

        override fun apply() {
            commit()
        }
    }
}
