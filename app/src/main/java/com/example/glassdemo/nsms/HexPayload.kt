package com.example.glassdemo.nsms

/** 指令输入的纯解析逻辑；允许 0x 前缀、逗号和空白，不接受截断或非法字节。 */
internal sealed interface HexPayload {
    class Valid(val normalized: String, val bytes: ByteArray) : HexPayload
    data class Invalid(val reason: String) : HexPayload

    companion object {
        private val separators = Regex("""[\s,]+""")
        private val digits = Regex("[0-9A-Fa-f]+")

        fun parse(input: String): HexPayload {
            val normalized = input.replace("0x", "", ignoreCase = true).replace(separators, "")
            if (normalized.isEmpty()) return Invalid("内容不能为空")
            if (normalized.length % 2 != 0 || !digits.matches(normalized)) {
                return Invalid("内容必须是偶数位十六进制数据")
            }
            val bytes = ByteArray(normalized.length / 2) { index ->
                normalized.substring(index * 2, index * 2 + 2).toInt(16).toByte()
            }
            return Valid(normalized, bytes)
        }
    }
}
