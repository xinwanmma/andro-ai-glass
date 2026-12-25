package com.example.glassdemo.demo

import android.content.Context
import android.net.Uri
import android.util.Xml
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipInputStream

/** Small local knowledge base for classroom demos; stores extracted text only. */
class KnowledgeBase(private val context: Context) {
    data class Item(val name: String, val text: String)
    private val file = File(context.filesDir, "knowledge.json")

    init {
        if (!file.exists()) {
            val seed = context.assets.open("展台.txt").bufferedReader().use { it.readText() }
            file.writeText(JSONArray().put(JSONObject().put("name", "展台.txt")
                .put("text", seed)).toString())
        }
    }

    fun items(): List<Item> = try {
        val array = JSONArray(file.readText())
        (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let { obj ->
            Item(obj.optString("name"), obj.optString("text"))
        } }
    } catch (_: Exception) { emptyList() }

    fun import(uri: Uri, name: String): Item {
        val raw = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: error("无法读取文件")
        require(raw.size <= 5 * 1024 * 1024) { "文件不能超过 5 MB" }
        val text = if (name.lowercase().endsWith(".docx")) extractDocx(raw)
            else if (name.lowercase().endsWith(".txt")) String(raw, Charsets.UTF_8)
            else error("仅支持 .docx 和 .txt")
        require(text.isNotBlank()) { "文档没有可读取的文字" }
        val item = Item(name, text.take(150_000))
        val list = items().filterNot { it.name == name } + item
        val array = JSONArray()
        list.forEach { array.put(JSONObject().put("name", it.name).put("text", it.text)) }
        file.writeText(array.toString())
        return item
    }

    fun remove(name: String) {
        val array = JSONArray()
        items().filterNot { it.name == name }.forEach {
            array.put(JSONObject().put("name", it.name).put("text", it.text))
        }
        file.writeText(array.toString())
    }

    fun search(query: String, limit: Int = 3): String {
        val stopPhrases = listOf("请介绍一下", "给我介绍", "介绍一下", "是什么", "什么是", "请问", "介绍", "告诉我", "告诉", "一下", "怎么", "如何", "为什么", "回答", "问题", "相关", "关于")
        val cleaned = stopPhrases.fold(query.lowercase()) { text, phrase -> text.replace(phrase, " ") }
        val chinese = Regex("[\\p{IsHan}]{2,}").findAll(cleaned).map { it.value }.toList()
        val english = Regex("[a-z0-9]{2,}").findAll(cleaned).map { it.value }
            .filterNot { it in setOf("what", "why", "how", "the", "and", "can", "you", "tell", "about", "please", "is") }
            .toList()
        val phrases = chinese.filter { it.length in 2..12 }.take(6) + english.take(6)
        val grams = chinese.flatMap { phrase ->
            (2..3).flatMap { size -> if (phrase.length >= size) phrase.windowed(size) else emptyList() }
        }.filterNot { it in setOf("请问", "一下", "介绍", "知识", "问题", "回答") }
            .distinct().take(18)
        if (phrases.isEmpty() && grams.isEmpty()) return ""
        val chunks = items().flatMap { item ->
            item.text.chunked(900).map { item.name to it }
        }
        return chunks.map { (name, text) ->
            val lowercase = text.lowercase()
            val score = phrases.sumOf { phrase -> if (lowercase.contains(phrase)) 5 else 0 } +
                grams.sumOf { gram -> if (lowercase.contains(gram)) (if (gram.length == 3) 3 else 2) else 0 }
            Triple(score, name, text)
        }.filter { it.first >= 3 }.sortedByDescending { it.first }.take(limit)
            .joinToString("\n\n") { "【${it.second}】${it.third}" }
    }

    private fun extractDocx(bytes: ByteArray): String {
        var xml: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    xml = zip.readBytes()
                    break
                }
                entry = zip.nextEntry
            }
        }
        val data = xml ?: error("不是有效的 Word .docx 文件")
        val parser = Xml.newPullParser().apply { setInput(ByteArrayInputStream(data), "UTF-8") }
        val out = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "t") out.append(parser.nextText())
            if (event == XmlPullParser.END_TAG && parser.name == "p") out.append('\n')
            event = parser.next()
        }
        return out.toString()
    }
}
