package com.example.glassdemo.demo

import android.util.Base64
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/** OpenAI-compatible endpoint. Supports normal JSON and SSE streaming responses. */
class ModelClient(private val openConnection: (URL) -> HttpURLConnection = {
    it.openConnection() as HttpURLConnection
}) {
    data class Message(val role: String, val content: String)

    /** Only send a provider's optional fields to the model that understands them. */
    private fun request(model: String): JSONObject =
        JSONObject().put("model", model).put("stream", true).apply {
            when (model.trim().lowercase()) {
                "spark-x2.6-4b" -> put("reasoning_effort", "none")
                "qwen4-max" -> put("enable_thinking", false)
            }
        }

    /** Keep one system message at the beginning for strict OpenAI-compatible templates. */
    internal fun normalizeSystemMessages(body: String): String {
        val request = JSONObject(body)
        val messages = request.optJSONArray("messages") ?: return body
        val instructions = ArrayList<String>()
        val conversation = JSONArray()
        for (index in 0 until messages.length()) {
            val message = messages.optJSONObject(index) ?: continue
            if (message.optString("role").equals("system", ignoreCase = true)) {
                message.optString("content").trim().takeIf(String::isNotEmpty)
                    ?.let(instructions::add)
            } else conversation.put(message)
        }
        val ordered = JSONArray()
        if (instructions.isNotEmpty()) ordered.put(JSONObject()
            .put("role", "system").put("content", instructions.joinToString("\n\n")))
        for (index in 0 until conversation.length()) ordered.put(conversation.get(index))
        request.put("messages", ordered)
        return request.toString()
    }

    /** Exercises the same streaming endpoint as chat with a small token budget. */
    fun testConnection(provider: DemoSettings.Provider, model: String): String {
        val body = request(model)
            .put("max_tokens", 16)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content", "请只回复 OK"))
                .put(JSONObject().put("role", "user").put("content", "连接测试")))
            .toString()
        return execute(provider, body, AtomicBoolean(false), {})
    }

    fun complete(provider: DemoSettings.Provider, model: String, messages: List<Message>,
                 cancelled: AtomicBoolean = AtomicBoolean(false), onDelta: (String) -> Unit = {}): String {
        val body = request(model).put("temperature", 0.3)
            .put("messages", JSONArray().apply {
                messages.forEach { put(JSONObject().put("role", it.role).put("content", it.content)) }
            }).toString()
        return execute(provider, body, cancelled, onDelta)
    }

    fun completeVision(provider: DemoSettings.Provider, model: String, prompt: String,
                       image: ByteArray, format: String): String {
        require(image.isNotEmpty()) { "眼镜未返回照片内容" }
        val encoded = Base64.encodeToString(image, Base64.NO_WRAP)
        val mime = if (format.contains("png", true)) "image/png" else "image/jpeg"
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url",
                JSONObject().put("url", "data:$mime;base64,$encoded")))
        val body = request(model).put("temperature", 0.2)
            .put("messages", JSONArray()
                .put(JSONObject().put("role", "system").put("content",
                    "你是眼镜视觉助手。只根据当前照片回答，不能看清时如实说明。简洁回答用户的问题。"))
                .put(JSONObject().put("role", "user").put("content", content))).toString()
        return execute(provider, body, AtomicBoolean(false), {})
    }

    private class ModelError(message: String) : IllegalStateException(message)

    private fun execute(provider: DemoSettings.Provider, body: String,
                        cancelled: AtomicBoolean, onDelta: (String) -> Unit): String {
        val base = provider.baseUrl.trim().trimEnd('/')
        require(base.startsWith("http://") || base.startsWith("https://")) { "模型 URL 需以 http:// 或 https:// 开头" }
        val endpoint = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
        return try {
            val connection = openConnection(URL(endpoint))
            try {
                connection.instanceFollowRedirects = false
                connection.requestMethod = "POST"
                connection.connectTimeout = 15_000
                connection.readTimeout = 90_000
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setRequestProperty("Accept", "text/event-stream, application/json")
                if (provider.apiKey.isNotBlank()) {
                    connection.setRequestProperty("Authorization", "Bearer ${provider.apiKey}")
                }
                connection.outputStream.use {
                    it.write(normalizeSystemMessages(body).toByteArray(Charsets.UTF_8))
                }
                val code = connection.responseCode
                if (code !in 200..299) throw httpError(code, provider.apiKey.isNotBlank())
                readReply(connection, cancelled, onDelta)
            } finally {
                connection.disconnect()
            }
        } catch (e: ModelError) {
            throw e
        } catch (_: SocketTimeoutException) {
            throw ModelError("模型请求超时，请检查网络或稍后重试")
        } catch (_: JSONException) {
            throw ModelError("模型响应格式异常，请检查接口兼容性")
        } catch (_: Exception) {
            // The UI displays exception messages. URLs, headers and response bodies may contain secrets.
            throw ModelError("模型请求失败，请检查网络、接口地址及授权配置")
        }
    }

    private fun httpError(code: Int, hasKey: Boolean): ModelError {
        val message = when (code) {
            in 300..399 -> "不跟随重定向，请填写最终接口地址"
            400, 422 -> "请检查模型名称及请求参数"
            401 -> if (hasKey) "请检查模型 API Key" else "请填写模型 API Key"
            403 -> "请检查模型服务的访问权限"
            404 -> "请确认 API 地址指向兼容接口根路径（通常以 /v1 结尾）"
            429 -> "请检查调用额度或稍后重试"
            else -> "请检查模型服务状态"
        }
        return ModelError("模型请求失败 HTTP $code：$message")
    }

    private fun readReply(connection: HttpURLConnection, cancelled: AtomicBoolean,
                          onDelta: (String) -> Unit): String {
        val result = StringBuilder()
        fun appendAnswer(json: JSONObject, field: String) {
            if (json.optJSONObject("error") != null) throw ModelError("模型服务返回错误，请检查配置")
            val choice = json.optJSONArray("choices")?.optJSONObject(0)
            // A reasoning-only chunk may have content set to JSONObject.NULL.
            val text = choice?.optJSONObject(field)?.opt("content") as? String ?: return
            if (text.isEmpty()) return
            result.append(text)
            onDelta(result.toString())
        }
        connection.inputStream.bufferedReader().use { reader ->
            if (connection.contentType.orEmpty().contains("text/event-stream", ignoreCase = true)) {
                while (!cancelled.get()) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    val event = try { JSONObject(data) } catch (_: JSONException) { continue }
                    appendAnswer(event, "delta")
                }
            } else if (!cancelled.get()) {
                appendAnswer(JSONObject(reader.readText()), "message")
            }
        }
        if (cancelled.get()) throw ModelError("请求已取消")
        val reply = result.toString().trim()
        if (reply.isEmpty()) throw ModelError("模型返回了空内容")
        return reply
    }
}
