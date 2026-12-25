package com.example.glassdemo.demo

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ModelMessageOrderDeviceTest {
    @Test fun systemInstructionsPrecedeHistoryInEveryModelRequest() {
        val original = JSONObject().put("model", "test-model").put("messages", JSONArray()
            .put(JSONObject().put("role", "system").put("content", "角色指令"))
            .put(JSONObject().put("role", "user").put("content", "上一问"))
            .put(JSONObject().put("role", "assistant").put("content", "上一答"))
            .put(JSONObject().put("role", "system").put("content", "本轮知识库指令"))
            .put(JSONObject().put("role", "user").put("content", "当前问题")))
        val messages = JSONObject(ModelClient().normalizeSystemMessages(original.toString()))
            .getJSONArray("messages")
        assertEquals(4, messages.length())
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertTrue(messages.getJSONObject(0).getString("content").contains("角色指令"))
        assertTrue(messages.getJSONObject(0).getString("content").contains("本轮知识库指令"))
        assertEquals("上一问", messages.getJSONObject(1).getString("content"))
        assertEquals("上一答", messages.getJSONObject(2).getString("content"))
        assertEquals("当前问题", messages.getJSONObject(3).getString("content"))
    }

    @Test fun normalizationKeepsVisionPayload() {
        val image = JSONArray().put(JSONObject().put("type", "image_url")
            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,AAAA")))
        val original = JSONObject().put("messages", JSONArray()
            .put(JSONObject().put("role", "system").put("content", "视觉助手"))
            .put(JSONObject().put("role", "user").put("content", image)))
        val messages = JSONObject(ModelClient().normalizeSystemMessages(original.toString()))
            .getJSONArray("messages")
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        assertEquals("data:image/jpeg;base64,AAAA", messages.getJSONObject(1)
            .getJSONArray("content").getJSONObject(0).getJSONObject("image_url").getString("url"))
    }
}
