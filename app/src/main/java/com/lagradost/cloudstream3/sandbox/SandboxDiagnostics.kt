package com.lagradost.cloudstream3.sandbox

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

/**
 * App side. The last few hundred things the sandbox did or failed at, so a problem can be seen
 * and copied from the phone itself. Kept in memory only; cleared when the app closes.
 */
object SandboxDiagnostics {
    private const val MAX_LINES = 400
    private const val MAX_LINE_LENGTH = 600
    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun add(source: String, line: String) {
        val clean = line.filter { it == '\n' || !it.isISOControl() }.take(MAX_LINE_LENGTH)
        val entry = "${time.format(Date())} [$source] $clean"
        synchronized(lines) {
            lines.addLast(entry)
            while (lines.size > MAX_LINES) lines.removeFirst()
        }
    }

    fun snapshot(): List<String> = synchronized(lines) { lines.toList() }

    fun clear() = synchronized(lines) { lines.clear() }
}
