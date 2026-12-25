package com.example.glassdemo.demo

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Private demo settings. The whole JSON document is encrypted with a device Keystore key. */
class DemoSettings(private val context: Context) {
    data class Provider(val id: String, val name: String, val baseUrl: String, val apiKey: String, val models: String) {
        fun modelNames(): List<String> = models.split(',', '，', '\n').map(String::trim).filter(String::isNotEmpty)
    }
    data class AgentProfile(val id: String, val name: String, val baseUrl: String,
                            val apiKey: String, val userId: String, val conversationId: String,
                            val vision: Boolean = false)
    data class AgentConfig(val agentId: String, val baseUrl: String, val apiKey: String,
                           val userId: String, val conversationId: String,
                           val vision: Boolean = false)
    data class AgentTurn(val question: String, val answer: String)

    private val prefs = context.getSharedPreferences("demo_secure_settings", Context.MODE_PRIVATE)
    private val alias = "glass_demo_settings_v1"

    // Keep local overrides when installing a new set of classroom defaults.
    // teacher-defaults.json 含服务凭据、被 .gitignore 排除；没有它时跳过预置，App 正常启动，可在设置里手动添加。
    init {
        val current = read()
        if (TeacherDefaults.needsUpdate(current)) {
            try {
                val profile = context.assets.open("teacher-defaults.json").bufferedReader().use {
                    JSONObject(it.readText())
                }
                if (TeacherDefaults.applyTo(current, profile)) write(current)
            } catch (_: Exception) {
                // 没有预置配置：使用空的/已有的本地设置
            }
        }
    }

    private fun secretKey(): SecretKey {
        val store = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return generator.generateKey()
    }

    private fun read(): JSONObject {
        return try {
            val encoded = prefs.getString("blob", null) ?: return JSONObject()
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
        } catch (_: Exception) { JSONObject() }
    }

    private fun write(json: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val bytes = cipher.iv + cipher.doFinal(json.toString().toByteArray(Charsets.UTF_8))
        prefs.edit().putString("blob", Base64.encodeToString(bytes, Base64.NO_WRAP)).apply()
    }

    fun providers(): List<Provider> {
        val array = read().optJSONArray("providers") ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.let { Provider(it.optString("id"), it.optString("name"),
                it.optString("url"), it.optString("key"), it.optString("models")) }
        }
    }

    fun saveProvider(provider: Provider) {
        val json = read()
        val list = providers().filterNot { it.id == provider.id } + provider
        val array = JSONArray()
        list.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name)
            .put("url", it.baseUrl).put("key", it.apiKey).put("models", it.models)) }
        json.put("providers", array)
        write(json)
    }

    fun removeProvider(id: String) {
        val json = read()
        val array = JSONArray()
        providers().filterNot { it.id == id }.forEach { array.put(JSONObject().put("id", it.id)
            .put("name", it.name).put("url", it.baseUrl).put("key", it.apiKey).put("models", it.models)) }
        json.put("providers", array)
        write(json)
    }

    fun newProvider(name: String, url: String, key: String, models: String) =
        Provider(UUID.randomUUID().toString(), name.trim(), url.trim(), key.trim(), models.trim())

    private fun resolveModel(selected: String): Pair<Provider, String>? {
        val parts = selected.split("::", limit = 2)
        val provider = providers().firstOrNull { it.id == parts.firstOrNull() } ?: return null
        val model = parts.getOrNull(1)?.takeIf { provider.modelNames().contains(it) }
            ?: provider.modelNames().firstOrNull() ?: return null
        return provider to model
    }

    fun defaultModel(): Pair<Provider, String>? = resolveModel(read().optString("default_model"))

    fun moduleModel(module: DemoModule): Pair<Provider, String>? =
        resolveModel(read().optJSONObject("selected")?.optString(module.name).orEmpty())

    fun selectedModel(module: DemoModule): Pair<Provider, String>? = moduleModel(module) ?: defaultModel()

    fun visionModel(): Pair<Provider, String>? = resolveModel(read().optString("vision_model"))

    fun selectVisionModel(provider: Provider, model: String) = edit("vision_model", "${provider.id}::$model")

    fun selectDefaultModel(provider: Provider, model: String) = edit("default_model", "${provider.id}::$model")

    fun clearModelOverride(module: DemoModule) {
        val json = read()
        json.optJSONObject("selected")?.remove(module.name)
        write(json)
    }

    fun selectModel(module: DemoModule, provider: Provider, model: String) {
        val json = read()
        val selected = json.optJSONObject("selected") ?: JSONObject()
        selected.put(module.name, "${provider.id}::$model")
        json.put("selected", selected)
        write(json)
    }

    fun agents(): List<AgentProfile> {
        val json = read()
        val array = json.optJSONArray("agents")
        if (array != null) return (0 until array.length()).mapNotNull { i ->
            array.optJSONObject(i)?.let {
                AgentProfile(it.optString("id"), it.optString("name"), it.optString("url"),
                    it.optString("key"), it.optString("user"), it.optString("conversation"),
                    it.optBoolean("vision", false))
            }
        }.filter { it.id.isNotBlank() && it.name.isNotBlank() }
        // The previous single-agent setting becomes the first user-managed scene.
        val url = json.optString("power_agent_url").trim()
        val key = json.optString("power_agent_key").trim()
        if (url.isBlank() || key.isBlank()) return emptyList()
        val migrated = listOf(AgentProfile("legacy-power", "电力智能体", url, key,
            json.optString("power_agent_user").ifBlank { UUID.randomUUID().toString() },
            json.optString("power_agent_conversation")))
        writeAgents(migrated)
        return migrated
    }

    fun agent(id: String?): AgentProfile? = agents().firstOrNull { it.id == id }

    fun agentConfig(id: String?): AgentConfig? = agent(id)?.let {
        if (it.baseUrl.isBlank() || it.apiKey.isBlank()) null
        else AgentConfig(it.id, it.baseUrl, it.apiKey, it.userId, it.conversationId, it.vision)
    }

    fun newAgent(name: String, url: String, key: String, vision: Boolean = false) = AgentProfile(
        UUID.randomUUID().toString(), name.trim(), url.trim().trimEnd('/'), key.trim(),
        UUID.randomUUID().toString(), "", vision)

    private fun writeAgents(list: List<AgentProfile>) {
        val json = read()
        val array = JSONArray()
        list.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name)
            .put("url", it.baseUrl).put("key", it.apiKey).put("user", it.userId)
            .put("conversation", it.conversationId).put("vision", it.vision)) }
        json.put("agents", array)
        listOf("power_agent_url", "power_agent_key", "power_agent_user", "power_agent_conversation")
            .forEach(json::remove)
        write(json)
    }

    fun saveAgent(profile: AgentProfile) {
        val existing = agents().firstOrNull { it.id == profile.id }
        val credentialsChanged = existing != null &&
            (existing.baseUrl != profile.baseUrl || existing.apiKey != profile.apiKey)
        val updated = profile.copy(
            baseUrl = profile.baseUrl.trim().trimEnd('/'), apiKey = profile.apiKey.trim(),
            conversationId = if (existing?.baseUrl == profile.baseUrl &&
                existing.apiKey == profile.apiKey) existing.conversationId else "")
        writeAgents(agents().filterNot { it.id == profile.id } + updated)
        if (credentialsChanged) clearAgentHistory(profile.id)
    }

    fun removeAgent(id: String) {
        writeAgents(agents().filterNot { it.id == id })
        clearAgentHistory(id)
    }

    fun saveAgentConversation(config: AgentConfig, conversationId: String) {
        if (conversationId.isBlank()) return
        val current = agent(config.agentId) ?: return
        if (current.baseUrl != config.baseUrl || current.apiKey != config.apiKey ||
            current.userId != config.userId ||
            current.conversationId != config.conversationId) return
        writeAgents(agents().map { if (it.id == config.agentId)
            it.copy(conversationId = conversationId) else it })
    }

    fun clearAgentConversation(id: String) {
        writeAgents(agents().map { if (it.id == id) it.copy(conversationId = "") else it })
        clearAgentHistory(id)
    }

    fun agentHistory(id: String): List<AgentTurn> {
        val array = read().optJSONObject("agent_histories")?.optJSONArray(id) ?: return emptyList()
        return (0 until array.length()).mapNotNull { i -> array.optJSONObject(i)?.let {
            AgentTurn(it.optString("question"), it.optString("answer"))
        } }
    }

    fun appendAgentTurn(id: String, question: String, answer: String) {
        if (agent(id) == null) return
        val json = read()
        val histories = json.optJSONObject("agent_histories") ?: JSONObject()
        val turns = (agentHistory(id) + AgentTurn(question, answer)).takeLast(3)
        val array = JSONArray()
        turns.forEach { array.put(JSONObject().put("question", it.question.take(500))
            .put("answer", it.answer.take(700))) }
        histories.put(id, array)
        json.put("agent_histories", histories)
        write(json)
    }

    private fun clearAgentHistory(id: String) {
        val json = read()
        json.optJSONObject("agent_histories")?.remove(id)
        write(json)
    }

    var aiuiAppId: String
        get() = read().optString("aiui_appid")
        set(value) = edit("aiui_appid", value.trim())
    var aiuiKey: String
        get() = read().optString("aiui_key")
        set(value) = edit("aiui_key", value.trim())
    var aiuiSecret: String
        get() = read().optString("aiui_secret")
        set(value) = edit("aiui_secret", value.trim())
    var textDisplayPackage: String
        get() = read().optString("display_package", "com.ifly.g19.textdisplay")
        set(value) = edit("display_package", value.trim())
    var ttsEnabled: Boolean
        get() = read().optBoolean("tts_enabled", true)
        set(value) { val json = read(); json.put("tts_enabled", value); write(json) }
    var aiuiSkillsEnabled: Boolean
        get() = read().optBoolean("aiui_skills_enabled", false)
        set(value) { val json = read(); json.put("aiui_skills_enabled", value); write(json) }

    private fun edit(key: String, value: String) { val json = read(); json.put(key, value); write(json) }
}

enum class DemoModule(val title: String, val hint: String) {
    TRANSLATE("双向翻译", "手机说英语，眼镜看中文；眼镜说中文，手机看英语"),
    CHAT("智能对话", "多轮问答，可使用轻量知识库"),
    ASSISTANT("手机助手", "识别并执行常见手机指令"),
    MEETING("会议纪要", "眼镜录音转写、摘要与文本导出"),
    POWER("智能体", "连接用户创建的智能体")
}
