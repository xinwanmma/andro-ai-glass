package com.example.glassdemo.demo

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ModelClientTest {
    private val provider = DemoSettings.Provider("test", "test", "https://example.invalid/v1", "", "")
    private val messages = listOf(ModelClient.Message("user", "你好"))

    /** Captures the request without opening a socket. */
    private class FakeConnection(
        private val response: String = """{"choices":[{"message":{"content":"OK"}}]}""",
        private val type: String = "application/json",
        private val status: Int = 200
    ) : HttpURLConnection(URL("https://example.invalid/v1/chat/completions")) {
        private val output = ByteArrayOutputStream()
        val body get() = JSONObject(output.toString("UTF-8"))
        var redirectsAtAuth: Boolean? = null

        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getOutputStream() = output
        override fun getInputStream() = response.byteInputStream()
        override fun getErrorStream() = response.byteInputStream()
        override fun getContentType() = type
        override fun getResponseCode() = status
        override fun setRequestProperty(key: String, value: String) {
            if (key == "Authorization") redirectsAtAuth = instanceFollowRedirects
            super.setRequestProperty(key, value)
        }
    }

    @Test
    fun connectionProbeAndChatUseOnlyTheSelectedModelsOptions() {
        for (model in listOf("spark-x2.6-4b", "qwen4-max", "other")) {
            for (probe in listOf(true, false)) {
                val connection = FakeConnection()
                val client = ModelClient { connection }
                val answer = if (probe) client.testConnection(provider, model)
                    else client.complete(provider, model, messages)
                assertEquals("OK", answer)
                val body = connection.body
                assertEquals(model, body.getString("model"))
                assertTrue(body.getBoolean("stream"))
                if (model == "spark-x2.6-4b") assertEquals("none", body.getString("reasoning_effort"))
                else assertFalse(body.has("reasoning_effort"))
                if (model == "qwen4-max") assertEquals(false, body.get("enable_thinking"))
                else assertFalse(body.has("enable_thinking"))
            }
        }
    }

    @Test
    fun streamSkipsReasoningAndNullContentAndStopsAtDone() {
        val connection = FakeConnection("""
            data: {"choices":[{"delta":{"reasoning_content":"hidden","content":null}}]}
            data: {"choices":[{"delta":{"content":"你"}}]}
            data: {"choices":[{"delta":{"reasoning_content":"hidden"}}]}
            data: {"choices":[{"delta":{"content":"好"}}]}
            data: {"choices":[]}
            data: [DONE]
            data: {"choices":[{"delta":{"content":"ignored"}}]}
        """.trimIndent(), "text/event-stream; charset=utf-8")
        val updates = mutableListOf<String>()
        val reply = ModelClient { connection }.complete(provider, "spark-x2.6-4b", messages) {
            updates.add(it)
        }
        assertEquals("你好", reply)
        assertEquals(listOf("你", "你好"), updates)
    }

    @Test
    fun jsonReasoningAloneDoesNotPassTheConnectionTest() {
        val connection = FakeConnection(
            """{"choices":[{"message":{"content":null,"reasoning_content":"hidden"}}]}""")
        val error = assertThrows(IllegalStateException::class.java) {
            ModelClient { connection }.testConnection(provider, "qwen4-max")
        }
        assertEquals("模型返回了空内容", error.message)
    }

    @Test
    fun redirectsAreDisabledBeforeAuthorizationAndServerErrorsStayPrivate() {
        val authenticated = provider.copy(apiKey = "test-marker")
        for (status in listOf(307, 400)) {
            val connection = FakeConnection("""{"error":{"message":"test-marker"}}""", status = status)
            val error = assertThrows(IllegalStateException::class.java) {
                ModelClient { connection }.testConnection(authenticated, "qwen4-max")
            }
            assertEquals(false, connection.redirectsAtAuth)
            assertTrue(error.message.orEmpty().contains("HTTP $status"))
            assertFalse(error.message.orEmpty().contains("test-marker"))
        }
    }

    @Test
    fun transportAndMalformedResponseErrorsCannotEchoPrivateDetails() {
        val clients = listOf(
            ModelClient { throw IOException("test-marker") },
            ModelClient { FakeConnection("invalid test-marker") },
            ModelClient { FakeConnection("""{"error":{"message":"test-marker"}}""") }
        )
        for (client in clients) {
            val error = assertThrows(IllegalStateException::class.java) {
                client.testConnection(provider, "spark-x2.6-4b")
            }
            assertFalse(error.message.orEmpty().contains("test-marker"))
            assertNull(error.cause)
        }
    }
}
