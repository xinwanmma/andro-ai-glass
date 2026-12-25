package com.example.glassdemo.demo

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.security.MessageDigest
import java.util.Base64

/** Service keys are distinct from the Dify console login. No console credentials are used here. */
internal object TeacherDefaults {
    const val TEXT_MODEL = "spark-x2.6-4b"
    const val VISION_MODEL = "qwen4-max"
    const val TEXT_URL = "https://maas-api.cn-huabei-1.xf-yun.com/v2"
    const val VISION_URL = "https://llm-bvj7lr0dtxi7sq3v.cn-beijing.maas.aliyuncs.com/compatible-mode/v1"
    const val DIFY_URL = "http://agents.ihuatek.com/v1"
    private const val PREVIOUS_DIFY_URL = "http://172.29.102.229/v1"
    private val agentNames = mapOf("han" to "汉画像石讲解", "rose" to "月季展位查询", "kcal" to "热量管家")
    private val visionAgents = setOf("kcal")
    // 版本 3 新增的预置智能体：只补给老手机，不复活用户手动删掉的旧条目。
    private val addedInVersion3 = setOf("kcal")

    // 旧工作区的 Key 只能发给原地址。只迁移仍在使用整套旧预置配置的条目。
    private val previousAgentKeys = mapOf(
        "han" to "ay17vD9gyhmGMMHsdfFiLoSYOXr/x+tfgz5V5D1er/k=",
        "rose" to "yMIjgyYE/BR3ZP0j7CsouHZT3Fu/IqUityMqoLPJ7wk="
    )

    private fun isPreviousKey(id: String, key: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return previousAgentKeys[id] == Base64.getEncoder().encodeToString(digest)
    }

    private fun agentUrl(id: String, key: String) =
        if (isPreviousKey(id, key)) PREVIOUS_DIFY_URL else DIFY_URL

    private fun previousAgents(current: JSONObject): List<JSONObject> {
        val agents = current.optJSONArray("agents") ?: return emptyList()
        return (0 until agents.length()).mapNotNull { agents.optJSONObject(it) }.filter {
            it.optString("id") in agentNames &&
                it.optString("url").trimEnd('/') == PREVIOUS_DIFY_URL &&
                isPreviousKey(it.optString("id"), it.optString("key"))
        }
    }

    private fun agentJson(id: String, name: String, key: String) = JSONObject()
        .put("id", id).put("name", name).put("url", agentUrl(id, key)).put("key", key)
        .put("user", UUID.randomUUID().toString()).put("conversation", "")
        .put("vision", id in visionAgents)

    private fun appendNewAgents(current: JSONObject, keys: JSONObject): Boolean {
        val agents = current.optJSONArray("agents") ?: return false
        val existing = (0 until agents.length()).mapNotNull { agents.optJSONObject(it)?.optString("id") }.toSet()
        var changed = false
        for ((id, name) in agentNames) {
            if (id !in addedInVersion3 || id in existing) continue
            agents.put(agentJson(id, name, keys.getString(id)))
            changed = true
        }
        return changed
    }

    private fun updateAgents(current: JSONObject, keys: JSONObject): Boolean {
        var changed = false
        for (agent in previousAgents(current)) {
            val id = agent.getString("id")
            val key = keys.getString(id)
            if (isPreviousKey(id, key)) continue
            agent.put("url", DIFY_URL).put("key", key).put("conversation", "")
            // 不把原平台的对话上下文转发到新工作区。
            current.optJSONObject("agent_histories")?.remove(id)
            changed = true
        }
        return changed
    }

    private val speechFields = listOf("aiui_appid", "aiui_key", "aiui_secret")
    // 只匹配完整的旧演示授权，保留手机上手动修改过的任一项。
    private const val PREVIOUS_SPEECH_DIGEST = "yNpp6RM5MMSW0E3M8coUFf+WFQpPsaO2IeGaBGPWBHE="

    fun needsUpdate(current: JSONObject) = !current.optBoolean("teacher_defaults") ||
        current.optInt("aiui_defaults_version") < 3 || previousAgents(current).isNotEmpty()

    private fun updateSpeech(current: JSONObject, keys: JSONObject) {
        val saved = speechFields.map { current.optString(it) }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(saved.joinToString("\n").toByteArray(Charsets.UTF_8))
        val wasDemo = Base64.getEncoder().encodeToString(digest) == PREVIOUS_SPEECH_DIGEST
        if (wasDemo || (!current.optBoolean("teacher_defaults") && saved.all { it.isBlank() })) {
            speechFields.forEach { current.put(it, keys.getString(it)) }
        }
        current.put("aiui_defaults_version", 2)
    }

    fun applyTo(current: JSONObject, keys: JSONObject): Boolean {
        if (!needsUpdate(current)) return false
        require(keys.getInt("v") == 1)
        for (field in listOf("spark", "qwen", "han", "rose", "kcal", "aiui_appid", "aiui_key")) {
            require(keys.getString(field).isNotBlank())
        }
        require(keys.getString("han") != keys.getString("rose"))
        val initialized = current.optBoolean("teacher_defaults")
        val refreshSpeech = !initialized || current.optInt("aiui_defaults_version") < 2
        if (refreshSpeech) updateSpeech(current, keys)
        val versionBumped = current.optInt("aiui_defaults_version") < 3
        current.put("aiui_defaults_version", 3)
        if (initialized) {
            val migrated = updateAgents(current, keys)
            val appended = appendNewAgents(current, keys)
            return migrated || appended || refreshSpeech || versionBumped
        }
        val providers = current.optJSONArray("providers") ?: JSONArray()
        fun provider(id: String, title: String, url: String, model: String): String {
            providers.put(JSONObject().put("id", id).put("name", title).put("url", url)
                .put("key", keys.getString(id)).put("models", model))
            return "$id::$model"
        }
        current.put("default_model", provider("spark", "讯飞星火", TEXT_URL, TEXT_MODEL))
        current.put("vision_model", provider("qwen", "阿里云百炼", VISION_URL, VISION_MODEL))
        current.put("providers", providers)

        val agents = current.optJSONArray("agents") ?: JSONArray()
        for ((id, name) in agentNames) {
            agents.put(agentJson(id, name, keys.getString(id)))
        }
        current.put("agents", agents)
        current.put("teacher_defaults", true)
        return true
    }
}
