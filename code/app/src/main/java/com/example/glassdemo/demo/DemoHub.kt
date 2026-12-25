package com.example.glassdemo.demo

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Process-local state shared by the foreground service and the visible demo screen. */
object DemoHub {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<() -> Unit>()
    private var nextBubbleId = 1L
    private val conversations = mutableMapOf<String, MutableList<ConversationBubble>>()
    private fun conversationKey(module: DemoModule, agentId: String? = activeAgentId): String =
        if (module == DemoModule.POWER) "POWER:${agentId.orEmpty()}" else module.name
    var running = false; private set
    var connection = "助手未开启"; private set
    var devices: List<Pair<String, String>> = emptyList(); private set
    var module = DemoModule.TRANSLATE; private set
    var selectedScene: DemoModule? = null; private set
    var activeAgentId: String? = null; private set
    var input = ""; private set
    var output = ""; private set
    var detail = ""; private set
    var meetingText = ""; private set
    var meetingSummary = ""; private set
    var meetingLiveLine = ""; private set
    var meetingEntries: List<MeetingEntry> = emptyList(); private set
    var phoneSpeaking = false; private set
    var glassRecording = false; private set
    var glassDraining = false; private set
    var translationBusy = false; private set
    var bluetoothAudioReady = false; private set
    var pcmLevel = 0f; private set
    var pcmFrames = 0L; private set
    var pcmDurationMs = 0L; private set
    var lastPcmAt = 0L; private set
    var playbackStatus = "尚未播报"; private set
    var recognitionStatus = "等待 AIUI 识别"; private set
    var meetingRecording = false; private set
    var languageA = "英语"; private set
    var languageB = "中文"; private set
    var pendingAction: AssistantAction? = null; private set

    fun listen(listener: () -> Unit) { main.post { listeners.add(listener); listener() } }
    fun unlisten(listener: () -> Unit) { main.post { listeners.remove(listener) } }
    private fun change(block: () -> Unit) {
        val notify = { block(); listeners.toList().forEach { it() } }
        if (Looper.myLooper() == Looper.getMainLooper()) notify() else main.post(notify)
    }
    fun running(value: Boolean) = change { running = value }
    fun connection(value: String) = change { connection = value }
    fun devices(value: List<Pair<String, String>>) = change { devices = value }
    fun module(value: DemoModule, agentId: String? = null) = change {
        module = value; selectedScene = value
        activeAgentId = if (value == DemoModule.POWER) agentId else null
        input = ""; output = ""; detail = ""
    }
    fun input(value: String) = change { input = value }
    fun output(value: String) = change { output = value }
    fun detail(value: String) = change { detail = value }
    fun meetingText(value: String) = change { meetingText = value }
    fun meetingSummary(value: String) = change { meetingSummary = value }
    fun resetMeeting() = change { meetingText = ""; meetingSummary = ""; meetingLiveLine = ""; meetingEntries = emptyList() }
    fun meetingLiveLine(value: String) = change { meetingLiveLine = value }
    fun addMeetingLine(time: String, value: String) = change {
        meetingLiveLine = ""
        meetingEntries = meetingEntries + MeetingEntry(time, value)
        meetingText = meetingEntries.filter { it.photoPath == null }
            .joinToString("\n") { "[${it.time}] ${it.text}" }
    }
    fun addMeetingPhoto(time: String, path: String) = change {
        meetingEntries = meetingEntries + MeetingEntry(time, "会议材料照片", path)
    }
    fun phoneSpeaking(value: Boolean) = change { phoneSpeaking = value }
    fun glassRecording(value: Boolean) = change { glassRecording = value }
    fun glassDraining(value: Boolean) = change { glassDraining = value }
    fun translationBusy(value: Boolean) = change { translationBusy = value }
    fun bluetoothAudioReady(value: Boolean) = change { bluetoothAudioReady = value }
    fun pcm(level: Float, frames: Long, durationMs: Long) = change {
        pcmLevel = level.coerceIn(0f, 1f)
        pcmFrames = frames
        pcmDurationMs = durationMs
        lastPcmAt = SystemClock.elapsedRealtime()
    }
    fun resetPcm() = change { pcmLevel = 0f; pcmFrames = 0; pcmDurationMs = 0; lastPcmAt = 0 }
    fun playbackStatus(value: String) = change { playbackStatus = value }
    fun recognitionStatus(value: String) = change { recognitionStatus = value }
    fun meetingRecording(value: Boolean) = change { meetingRecording = value }
    fun languages(a: String, b: String) = change { languageA = a; languageB = b }
    fun action(value: AssistantAction?) = change { pendingAction = value }
    fun bubbles(module: DemoModule): List<ConversationBubble> =
        conversations[conversationKey(module)]?.toList().orEmpty()
    fun clearAgentBubbles(id: String) = change { conversations.remove(conversationKey(DemoModule.POWER, id)) }
    fun addBubble(module: DemoModule, own: Boolean, avatar: String, label: String,
                  value: String, pending: Boolean = false, agentId: String? = activeAgentId): Long {
        val id = nextBubbleId++
        change {
            conversations.getOrPut(conversationKey(module, agentId)) { mutableListOf() }
                .add(ConversationBubble(id, own, avatar, label, value, pending))
        }
        return id
    }
    fun addVoiceBubble(module: DemoModule, path: String, durationMs: Long,
                       agentId: String? = activeAgentId): Long {
        val id = nextBubbleId++
        change {
            conversations.getOrPut(conversationKey(module, agentId)) { mutableListOf() }
                .add(ConversationBubble(id, true, "我", "眼镜语音", voiceBubbleText(durationMs, "正在识别…"),
                    true, path, durationMs))
        }
        return id
    }
    fun addTranslationBubble(fromPhone: Boolean, path: String, durationMs: Long,
                             sourceLanguage: String, targetLanguage: String): Long {
        val id = nextBubbleId++
        change {
            conversations.getOrPut(conversationKey(DemoModule.TRANSLATE)) { mutableListOf() }
                .add(ConversationBubble(id, fromPhone, if (fromPhone) "A" else "B",
                    if (fromPhone) "A · 手机" else "B · 眼镜", "正在识别原文…", true,
                    path, durationMs, "等待译文…", sourceLanguage, targetLanguage))
        }
        return id
    }
    fun updateTranslationBubble(id: Long, source: String? = null, translation: String? = null,
                                pending: Boolean? = null, playable: Boolean? = null,
                                sourceLanguage: String? = null, targetLanguage: String? = null) = change {
        val list = conversations[conversationKey(DemoModule.TRANSLATE)] ?: return@change
        val index = list.indexOfFirst { it.id == id }
        if (index >= 0) {
            val old = list[index]
            list[index] = old.copy(text = source ?: old.text,
                sourceLanguage = sourceLanguage ?: old.sourceLanguage,
                targetLanguage = targetLanguage ?: old.targetLanguage,
                translationText = translation ?: old.translationText,
                pending = pending ?: old.pending,
                translationPlayable = playable ?: old.translationPlayable)
        }
    }
    fun voiceBubbleText(durationMs: Long, transcript: String): String =
        "▶ 语音 ${"%.1f".format(durationMs / 1000.0)} 秒\n$transcript"
    fun updateBubble(module: DemoModule, id: Long, value: String, pending: Boolean = false,
                     avatar: String? = null, label: String? = null,
                     agentId: String? = activeAgentId) = change {
        val list = conversations[conversationKey(module, agentId)] ?: return@change
        val index = list.indexOfFirst { it.id == id }
        if (index >= 0) list[index] = list[index].copy(text = value, pending = pending,
            avatar = avatar ?: list[index].avatar, label = label ?: list[index].label)
    }
    fun setBubbleImage(module: DemoModule, id: Long, path: String,
                       agentId: String? = activeAgentId) = change {
        val list = conversations[conversationKey(module, agentId)] ?: return@change
        val index = list.indexOfFirst { it.id == id }
        if (index >= 0) list[index] = list[index].copy(imagePath = path)
    }
}

data class AssistantAction(val title: String, val kind: String, val value: String,
                           val extra: String = "")
data class MeetingEntry(val time: String, val text: String, val photoPath: String? = null)
data class ConversationBubble(val id: Long, val own: Boolean, val avatar: String,
                              val label: String, val text: String, val pending: Boolean,
                              val audioPath: String? = null, val audioDurationMs: Long = 0L,
                              val translationText: String? = null,
                              val sourceLanguage: String = "", val targetLanguage: String = "",
                              val translationPlayable: Boolean = false,
                              val imagePath: String? = null)
