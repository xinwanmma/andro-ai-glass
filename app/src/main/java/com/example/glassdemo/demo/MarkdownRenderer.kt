package com.example.glassdemo.demo

import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan

/** Small, dependency-free Markdown renderer for model replies in the demo chat. */
object MarkdownRenderer {
    private const val SPAN = Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
    private val heading = Regex("^(#{1,6})\\s+(.+)$")
    private val bullet = Regex("^(\\s*)[-*+]\\s+(.+)$")
    private val numbered = Regex("^(\\s*)(\\d+)[.)]\\s+(.+)$")
    private val quote = Regex("^>\\s?(.*)$")
    private val tableDivider = Regex("^\\s*\\|?\\s*:?-{3,}:?(\\s*\\|\\s*:?-{3,}:?)*\\s*\\|?\\s*$")

    fun render(markdown: String, accent: Int, muted: Int, codeBackground: Int): CharSequence {
        val out = SpannableStringBuilder()
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var inCode = false
        lines.forEachIndexed { index, raw ->
            val line = raw.trimEnd()
            if (line.trimStart().startsWith("```")) {
                inCode = !inCode
                return@forEachIndexed
            }
            val start = out.length
            when {
                inCode -> {
                    out.append(line.ifBlank { " " })
                    out.setSpan(TypefaceSpan("monospace"), start, out.length, SPAN)
                    out.setSpan(BackgroundColorSpan(codeBackground), start, out.length, SPAN)
                }
                heading.matches(line) -> {
                    val match = heading.matchEntire(line)!!
                    appendInline(out, match.groupValues[2], accent, codeBackground)
                    out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, SPAN)
                    out.setSpan(RelativeSizeSpan(when (match.groupValues[1].length) {
                        1 -> 1.3f; 2 -> 1.2f; 3 -> 1.1f; else -> 1.05f
                    }), start, out.length, SPAN)
                }
                bullet.matches(line) -> {
                    val match = bullet.matchEntire(line)!!
                    out.append("  ".repeat((match.groupValues[1].length / 2).coerceAtMost(3)))
                    out.append("•  ")
                    appendInline(out, match.groupValues[2], accent, codeBackground)
                }
                numbered.matches(line) -> {
                    val match = numbered.matchEntire(line)!!
                    out.append("  ".repeat((match.groupValues[1].length / 2).coerceAtMost(3)))
                    out.append(match.groupValues[2]).append(".  ")
                    appendInline(out, match.groupValues[3], accent, codeBackground)
                }
                quote.matches(line) -> {
                    out.append("│  ")
                    appendInline(out, quote.matchEntire(line)!!.groupValues[1], accent, codeBackground)
                    out.setSpan(ForegroundColorSpan(muted), start, out.length, SPAN)
                }
                line.trim() in setOf("---", "***", "___") -> out.append("────────")
                line.contains('|') && line.count { it == '|' } >= 2 && !tableDivider.matches(line) -> {
                    val cells = line.trim().trim('|').split('|').map(String::trim)
                    cells.forEachIndexed { cellIndex, cell ->
                        if (cellIndex > 0) out.append("   ·   ")
                        appendInline(out, cell, accent, codeBackground)
                    }
                }
                tableDivider.matches(line) -> return@forEachIndexed
                else -> appendInline(out, line, accent, codeBackground)
            }
            if (index < lines.lastIndex) out.append('\n')
        }
        return out
    }

    fun plainText(markdown: String): String = render(markdown, 0, 0, 0).toString()
        .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s*"), "")
        .replace("**", "")
        .replace("__", "")
        .replace("~~", "")
        .replace("`", "")
        .replace(Regex("(?m)(?<=\\s)[*_](?=\\S)"), "")
        .replace(Regex("(?m)(?<=\\S)[*_](?=\\s|$)"), "")
        .trim()

    private fun appendInline(out: SpannableStringBuilder, value: String, accent: Int, codeBackground: Int) {
        var index = 0
        while (index < value.length) {
            val marker = when {
                value.startsWith("**", index) -> "**"
                value.startsWith("__", index) -> "__"
                value.startsWith("~~", index) -> "~~"
                value[index] == '`' -> "`"
                value[index] == '*' -> "*"
                value[index] == '_' && (index == 0 || !value[index - 1].isLetterOrDigit()) -> "_"
                else -> null
            }
            if (value[index] == '\\' && index + 1 < value.length && value[index + 1] in "*`_~[]\\") {
                out.append(value[index + 1]); index += 2; continue
            }
            if (value[index] == '[') {
                val close = value.indexOf("](", index + 1)
                val end = if (close >= 0) value.indexOf(')', close + 2) else -1
                if (end > close) {
                    val url = value.substring(close + 2, end)
                    if (url.startsWith("https://") || url.startsWith("http://")) {
                        val start = out.length
                        appendInline(out, value.substring(index + 1, close), accent, codeBackground)
                        out.setSpan(URLSpan(url), start, out.length, SPAN)
                        out.setSpan(ForegroundColorSpan(accent), start, out.length, SPAN)
                        index = end + 1
                        continue
                    }
                }
            }
            if (marker != null) {
                val end = value.indexOf(marker, index + marker.length)
                if (end > index + marker.length) {
                    val start = out.length
                    if (marker == "`") out.append(value.substring(index + 1, end))
                    else appendInline(out, value.substring(index + marker.length, end), accent, codeBackground)
                    if (out.length > start) when (marker) {
                        "**", "__" -> out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, SPAN)
                        "*", "_" -> out.setSpan(StyleSpan(Typeface.ITALIC), start, out.length, SPAN)
                        "~~" -> out.setSpan(StrikethroughSpan(), start, out.length, SPAN)
                        "`" -> {
                            out.setSpan(TypefaceSpan("monospace"), start, out.length, SPAN)
                            out.setSpan(BackgroundColorSpan(codeBackground), start, out.length, SPAN)
                        }
                    }
                    index = end + marker.length
                    continue
                }
            }
            out.append(value[index])
            index++
        }
    }
}
