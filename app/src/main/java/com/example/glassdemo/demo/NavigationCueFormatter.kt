package com.example.glassdemo.demo

/** Adds a cue only when the navigation text itself supports that direction. */
object NavigationCueFormatter {
    fun format(raw: String): String {
        val text = raw.trim().replace(Regex("\\s+"), " ")
        if (text.isEmpty()) return ""
        val cue = when {
            listOf("掉头", "调头", "折返").any(text::contains) -> "↶"
            listOf("靠左", "左前方", "向左前方").any(text::contains) -> "↖"
            listOf("靠右", "右前方", "向右前方").any(text::contains) -> "↗"
            listOf("左转", "左拐").any(text::contains) -> "←"
            listOf("右转", "右拐").any(text::contains) -> "→"
            listOf("直行", "继续向前").any(text::contains) -> "↑"
            listOf("到达", "目的地").any(text::contains) -> "◎"
            else -> "◇"
        }
        return "$cue ${text.replace("：", " · ")}"
    }
}
