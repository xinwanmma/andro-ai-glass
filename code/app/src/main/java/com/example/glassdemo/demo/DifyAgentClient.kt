package com.example.glassdemo.demo

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Dify chat and workflow Service API adapter. Credentials are never written to logs. */
class DifyAgentClient {
    data class Reply(val text: String, val conversationId: String)
    data class AppInfo(val name: String, val mode: String)

    fun info(baseUrl: String, apiKey: String): AppInfo {
        val connection = open(baseUrl, apiKey, "/info", "GET")
        try {
            checkResponse(connection)
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            return AppInfo(json.optString("name"), json.optString("mode"))
        } finally {
            connection.disconnect()
        }
    }

    /** Uploads a photo through /files/upload and returns the upload_file_id. */
    fun uploadFile(config: DemoSettings.AgentConfig, image: ByteArray, format: String): String {
        val png = format.contains("png", true)
        val mime = if (png) "image/png" else "image/jpeg"
        val filename = "glasses_${System.currentTimeMillis()}.${if (png) "png" else "jpg"}"
        val boundary = "----GlassDemo${UUID.randomUUID().toString().replace("-", "")}"
        val head = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Disposition: form-data; name=\"user\"\r\n\r\n")
            append(config.userId).append("\r\n")
            append("--").append(boundary).append("\r\n")
            append("Content-Disposition: form-data; name=\"file\"; filename=\"").append(filename).append("\"\r\n")
            append("Content-Type: ").append(mime).append("\r\n\r\n")
        }.toByteArray(Charsets.UTF_8)
        val tail = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
        val connection = open(config.baseUrl, config.apiKey, "/files/upload", "POST")
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        connection.setRequestProperty("Accept", "application/json")
        connection.setFixedLengthStreamingMode(head.size + image.size + tail.size)
        try {
            connection.outputStream.use { out ->
                out.write(head)
                out.write(image)
                out.write(tail)
            }
            checkResponse(connection)
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val id = json.optString("id").ifBlank { json.optString("file_id") }
            require(id.isNotBlank()) { "平台未返回图片 ID，无法发送照片" }
            return id
        } finally {
            connection.disconnect()
        }
    }

    fun chat(config: DemoSettings.AgentConfig, question: String,
             history: List<DemoSettings.AgentTurn> = emptyList(),
             uploadedFileId: String? = null,
             onDelta: (String) -> Unit = {}): Reply {
        val reply = requestChat(config, question, history, uploadedFileId, onDelta)
        if (reply != null) return reply
        if (uploadedFileId != null)
            error("该智能体是工作流类型，不支持图片提问，请改用对话流（Chatflow）应用")
        return runWorkflow(config, question, onDelta)
    }

    private fun requestChat(config: DemoSettings.AgentConfig, question: String,
                            history: List<DemoSettings.AgentTurn>, uploadedFileId: String?,
                            onDelta: (String) -> Unit): Reply? {
        val connection = open(config.baseUrl, config.apiKey, "/chat-messages", "POST")
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.setRequestProperty("Accept", "text/event-stream")
        val body = JSONObject()
            .put("inputs", JSONObject())
            .put("query", contextualQuery(question, history))
            .put("user", config.userId)
            .put("response_mode", "streaming")
            .put("conversation_id", config.conversationId)
        if (!uploadedFileId.isNullOrBlank()) {
            body.put("files", JSONArray().put(JSONObject()
                .put("type", "image")
                .put("transfer_method", "local_file")
                .put("upload_file_id", uploadedFileId)))
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode == 400) {
                val rejection = connection.errorStream?.bufferedReader()?.use { reader ->
                    runCatching { JSONObject(reader.readText()) }.getOrNull()
                }
                if (rejection?.optString("code") == "not_chat_app") return null
                val detail = rejection?.optString("message").orEmpty()
                if (detail.isNotBlank()) error("智能体接口 HTTP 400：${detail.lineSequence().first().take(140)}")
            }
            checkResponse(connection)
            val answer = StringBuilder()
            var conversationId = config.conversationId
            var agentChunks = false
            var streamError = ""
            connection.inputStream.bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    val event = runCatching { JSONObject(data) }.getOrNull() ?: continue
                    conversationId = event.optString("conversation_id")
                        .ifBlank { conversationId }
                    when (event.optString("event")) {
                        "agent_message" -> {
                            agentChunks = true
                            val chunk = event.optString("answer")
                            if (chunk.isNotEmpty()) {
                                answer.append(chunk)
                                onDelta(answer.toString())
                            }
                        }
                        "message" -> {
                            val chunk = event.optString("answer")
                            if (chunk.isNotEmpty()) {
                                if (agentChunks) {
                                    answer.setLength(0)
                                    answer.append(chunk)
                                } else answer.append(chunk)
                                onDelta(answer.toString())
                            }
                        }
                        "workflow_finished" -> {
                            val result = event.optJSONObject("data")
                            if (result?.optString("status") == "failed")
                                streamError = result.optString("error")
                            if (answer.isEmpty()) {
                                val output = result?.optJSONObject("outputs")?.optString("answer").orEmpty()
                                if (output.isNotEmpty()) {
                                    answer.append(output)
                                    onDelta(answer.toString())
                                }
                            }
                        }
                        "error" -> streamError = event.optString("message")
                        "message_end" -> break
                    }
                }
            }
            if (streamError.isNotBlank()) error(summarizeError(streamError))
            val text = answer.toString().trim()
            require(text.isNotEmpty()) { "智能体没有返回文字，请检查平台工作流" }
            return Reply(text, conversationId)
        } finally {
            connection.disconnect()
        }
    }

    private fun runWorkflow(config: DemoSettings.AgentConfig, question: String,
                            onDelta: (String) -> Unit): Reply {
        val input = question.trim()
        require(input.isNotEmpty()) { "请输入工作流需要的文字" }
        val variable = workflowInputVariable(config)
        val connection = open(config.baseUrl, config.apiKey, "/workflows/run", "POST")
        connection.doOutput = true
        connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        connection.setRequestProperty("Accept", "text/event-stream")
        val body = JSONObject()
            .put("inputs", JSONObject().put(variable, input))
            .put("user", config.userId)
            .put("response_mode", "streaming")
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            checkResponse(connection)
            connection.inputStream.bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val event = runCatching { JSONObject(line.removePrefix("data:").trim()) }.getOrNull()
                        ?: continue
                    when (event.optString("event")) {
                        "error" -> {
                            val message = (event.opt("message") as? String).orEmpty()
                            error(summarizeError(message.ifBlank { "工作流运行出错" }))
                        }
                        "workflow_finished" -> {
                            val result = event.optJSONObject("data") ?: error("工作流未返回运行结果")
                            if (result.optString("status") != "succeeded") {
                                val message = (result.opt("error") as? String).orEmpty()
                                error(summarizeError(message.ifBlank { "工作流运行未成功" }))
                            }
                            val answer = workflowAnswer(result.optJSONObject("outputs"))
                            onDelta(answer)
                            return Reply(answer, "")
                        }
                    }
                }
            }
            error("工作流连接已结束，未收到运行结果")
        } finally {
            connection.disconnect()
        }
    }

    private fun workflowInputVariable(config: DemoSettings.AgentConfig): String {
        val connection = open(config.baseUrl, config.apiKey, "/parameters", "GET")
        try {
            checkResponse(connection)
            val parameters = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val form = parameters.optJSONArray("user_input_form")
                ?: error("工作流未返回输入配置")
            return (0 until form.length()).mapNotNull { index ->
                form.optJSONObject(index)?.optJSONObject("text-input")?.optString("variable")
                    ?.trim()?.takeIf(String::isNotEmpty)
            }.singleOrNull() ?: error("工作流需要配置一个文本输入")
        } finally {
            connection.disconnect()
        }
    }

    private fun workflowAnswer(outputs: JSONObject?): String {
        if (outputs == null) error("工作流未返回文字，请检查平台的输出配置")
        val answer = (outputs.opt("answer") as? String)?.trim()
        if (!answer.isNullOrEmpty()) return answer
        return outputs.keys().asSequence()
            .mapNotNull { (outputs.opt(it) as? String)?.trim()?.takeIf(String::isNotEmpty) }
            .singleOrNull() ?: error("工作流需要返回 answer 或一个可显示的文字输出")
    }

    private fun contextualQuery(question: String, history: List<DemoSettings.AgentTurn>): String {
        if (history.isEmpty()) return question
        return buildString {
            append("以下是本次会话之前的对话，请结合上下文回答最后的用户问题。\n")
            history.takeLast(3).forEach {
                append("用户：").append(it.question.take(500)).append("\n")
                append("智能体：").append(it.answer.take(700)).append("\n")
            }
            append("当前用户问题：").append(question)
        }
    }

    private fun open(baseUrl: String, apiKey: String, path: String, method: String): HttpURLConnection {
        val base = baseUrl.trim().trimEnd('/')
        require(base.startsWith("http://") || base.startsWith("https://")) {
            "智能体 URL 需以 http:// 或 https:// 开头"
        }
        val endpoint = if (base.endsWith(path)) base else "$base$path"
        return (URL(endpoint).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 120_000
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
    }

    private fun checkResponse(connection: HttpURLConnection) {
        val code = connection.responseCode
        if (code in 200..299) return
        val detail = runCatching {
            connection.errorStream?.bufferedReader()?.use { it.readText() }
        }.getOrNull().orEmpty()
        val remote = runCatching { JSONObject(detail).optString("message") }.getOrNull()
            ?.lineSequence()?.firstOrNull()?.take(140).orEmpty()
        val message = when (code) {
            401 -> "智能体 API Key 无效"
            403 -> "智能体接口无访问权限"
            404 -> "智能体接口不存在（HTTP 404），请检查 API 地址或平台是否支持图片上传"
            413 -> "图片太大，平台拒绝上传"
            415 -> "平台不支持这种图片格式"
            429 -> "智能体平台请求受限或模型额度不足"
            else -> buildString {
                append("智能体接口 HTTP $code")
                if (remote.isNotBlank()) append("：").append(remote)
            }
        }
        error(message)
    }

    private fun summarizeError(raw: String): String = when {
        raw.contains("余额不足") || raw.contains("无可用资源包") ->
            "智能体平台模型余额不足或无可用资源包，请在平台更换模型或补充额度"
        raw.contains("rate limit", true) || raw.contains("频率限制") ->
            "智能体平台请求过于频繁，请稍后重试"
        else -> "智能体平台调用失败：${raw.lineSequence().firstOrNull().orEmpty().take(180)}"
    }
}
