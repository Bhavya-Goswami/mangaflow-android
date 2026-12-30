package com.mangaflow.app

/**
 * Boxed ASCII readout for the lite edition's empty states and status lines.
 *
 * Only plain ASCII (`+`, `-`, `|`) is used: every bundled font has those
 * glyphs, while box-drawing characters (╭ ╰ ─) are missing from Space Mono and
 * Doto. The caller renders it in a monospace face with letter spacing 0, or
 * the columns stop lining up.
 */
object Ascii {

    /** Draws a frame around [lines], padded to the widest line. */
    fun box(vararg lines: String): String {
        val width = lines.maxOfOrNull { it.length } ?: 0
        val rule = "+" + "-".repeat(width + 2) + "+"
        return buildString {
            append(rule).append('\n')
            for (line in lines) {
                append("| ").append(line.padEnd(width)).append(" |\n")
            }
            append(rule)
        }
    }

    /** Single-line telemetry framing: `LABEL / VALUE :: STATUS`. */
    fun line(label: String, value: String, status: String? = null): String {
        val base = "$label / $value"
        return if (status.isNullOrBlank()) base else "$base :: $status"
    }
}
