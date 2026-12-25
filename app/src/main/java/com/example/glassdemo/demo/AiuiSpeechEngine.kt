package com.example.glassdemo.demo

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.AudioDeviceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.iflytek.aiui.AIUIAgent
import com.iflytek.aiui.AIUIConstant
import com.iflytek.aiui.AIUIEvent
import com.iflytek.aiui.AIUIListener
import com.iflytek.aiui.AIUIMessage
import com.iflytek.aiui.AIUISetting
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

enum class PlaybackTarget { GLASSES, PHONE }

/** External 16 kHz PCM from glasses/phone -> AIUI ASR; AIUI cloud TTS -> selected AudioTrack output. */
class AiuiSpeechEngine(private val context: Context, private val settings: DemoSettings,
                       private val initialRecognitionLanguage: String = "中文",
                       private val translationMode: Boolean = false,
                       private val onSilence: () -> Unit = {},
                       private val onText: (String) -> Unit, private val onStatus: (String) -> Unit,
                       private val onPartialText: (String) -> Unit = {},
                       private val onRecognitionStatus: (String) -> Unit,
                       private val onPlaybackStatus: (String) -> Unit,
                       private val onSkill: (AiuiSkillAnswer) -> Unit) {
    private var agent: AIUIAgent? = null
    @Volatile private var stopped = false
    private val playbackExecutor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var cloudReconnectAttempt = 0
    private val cloudReconnect = object : Runnable {
        override fun run() {
            val shouldRetry = synchronized(pcmLock) { manualUtterance && !cloudConnected }
            if (!shouldRetry || agent == null) return
            if (cloudReconnectAttempt >= 6) {
                onRecognitionStatus("AIUI 重连失败，录音仍保留在本机；请检查网络或账号额度")
                return
            }
            cloudReconnectAttempt++
            onRecognitionStatus("AIUI 重连中（$cloudReconnectAttempt/6），音频暂存本机")
            try {
                agent?.sendMessage(AIUIMessage(if (cloudReconnectAttempt == 3)
                    AIUIConstant.CMD_RESET else AIUIConstant.CMD_START, 0, 0, "", null))
            } catch (e: Exception) { Log.w("AiuiSpeechEngine", "AIUI reconnect failed", e) }
            main.postDelayed(this, 3_000L)
        }
    }
    @Volatile private var track: AudioTrack? = null
    private var pendingSpeak: Runnable? = null
    private val playbackGeneration = AtomicLong(0)
    @Volatile private var targetBluetoothName: String? = null
    @Volatile private var playbackTarget = PlaybackTarget.GLASSES
    @Volatile private var phoneCommunicationRoute = false
    private val audioManager by lazy { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private var boostedStream: Int? = null
    private var originalVolume = 0
    private var boostedVolume = 0
    @Volatile private var speaking = false
    private val iatParts = sortedMapOf<Int, String>()
    @Volatile private var cloudConnected = false
    private var lastFeedStatusAt = 0L
    private val pcmLock = Any()
    private val pendingPcm = ArrayDeque<ByteArray>()
    private var pendingBytes = 0
    private var manualUtterance = false
    private var stopAfterBuffered = false

    fun isReady(): Boolean = agent != null
    fun canRecord(translating: Boolean) = isReady() && cloudConnected && translationMode == translating
    fun isCloudConnected(): Boolean = cloudConnected
    fun isSpeaking(): Boolean = speaking || pendingSpeak != null || track != null

    fun start(): Boolean {
        if (agent != null) return true
        if (settings.aiuiAppId.isBlank() || settings.aiuiKey.isBlank()) {
            onStatus("请先配置讯飞 AIUI AppID 和 Key")
            return false
        }
        return try {
            stopped = false
            AIUISetting.setAIUIDir(context.filesDir.resolve("aiui").absolutePath)
            AIUISetting.setSaveDataLog(false)
            val devicePrefs = context.getSharedPreferences("aiui_device", Context.MODE_PRIVATE)
            val serial = devicePrefs.getString("sn", null) ?: UUID.randomUUID().toString()
                .replace("-", "").also { devicePrefs.edit().putString("sn", it).apply() }
            AIUISetting.setSystemInfo("sn", serial)
            val config = JSONObject()
                .put("login", JSONObject().put("appid", settings.aiuiAppId)
                    .put("key", settings.aiuiKey).put("api_secret", settings.aiuiSecret))
                .put("global", JSONObject().put("scene", "main_box").put("aiui_ver", "3"))
                // 翻译已由按钮确定录音边界，避免本地再裁剪，导致云端把短句判成静音。
                .put("vad", JSONObject().put("vad_enable", if (translationMode) "0" else "1").put("engine_type", "evad")
                    .put("res_type", "assets").put("res_path", "vad/evad_16k.jet").put("vad_eos", "900"))
                .put("iat", JSONObject().put("sample_rate", "16000").put("data_encoding", "raw")
                    .put("language", recognitionCode(initialRecognitionLanguage)).put("accent", "mandarin"))
                .put("attachparams", JSONObject().put("iat_params", iatParams(initialRecognitionLanguage)))
                .put("speech", JSONObject().put("data_source", "user").put("wakeup_mode", "off")
                    .put("interact_mode", "continuous").put("work_mode", "intent"))
                .put("tts", JSONObject().put("play_mode", "user").put("voice_name", "xiaoyan"))
                .put("log", JSONObject().put("debug_log", "0").put("save_datalog", "0"))
            agent = AIUIAgent.createAgent(context, config.toString(), AIUIListener(::handleEvent))
                ?: error("AIUIAgent 创建失败，请检查密钥和 SDK 授权")
            agent?.sendMessage(AIUIMessage(AIUIConstant.CMD_START, 0, 0, "", null))
            onStatus("讯飞 AIUI 已启动")
            onRecognitionStatus("AIUI 已启动，等待云端连接")
            true
        } catch (e: Throwable) {
            stopped = true
            Log.e("AiuiSpeechEngine", "AIUI start failed", e)
            onStatus("AIUI 启动失败：${e.message}")
            agent = null
            false
        }
    }

    fun feedPcm(pcm: ByteArray) {
        if (pcm.isEmpty() || agent == null) return
        synchronized(pcmLock) {
            if (manualUtterance && !cloudConnected) {
                pendingPcm.addLast(pcm.copyOf())
                pendingBytes += pcm.size
                while (pendingBytes > 1_920_000 && pendingPcm.isNotEmpty())
                    pendingBytes -= pendingPcm.removeFirst().size
                return
            }
            flushPendingPcmLocked()
            writePcm(pcm)
        }
    }

    private fun writePcm(pcm: ByteArray) {
        val now = SystemClock.elapsedRealtime()
        if (cloudConnected && now - lastFeedStatusAt >= 2_000L) {
            lastFeedStatusAt = now
            onRecognitionStatus("正在向 AIUI 提交眼镜 PCM")
        }
        try { agent?.sendMessage(AIUIMessage(AIUIConstant.CMD_WRITE, 0, 0,
            "data_type=audio,sample_rate=16000", pcm)) }
        catch (e: Throwable) { onStatus("音频提交失败：${e.message}") }
    }

    private fun flushPendingPcmLocked() {
        while (pendingPcm.isNotEmpty()) {
            val frame = pendingPcm.removeFirst()
            pendingBytes -= frame.size
            writePcm(frame)
        }
        if (stopAfterBuffered) {
            stopAfterBuffered = false
            manualUtterance = false
            sendStopWrite()
        }
    }

    fun beginUtterance() {
        val current = agent ?: return
        cloudReconnectAttempt = 0
        main.removeCallbacks(cloudReconnect)
        synchronized(pcmLock) {
            pendingPcm.clear()
            pendingBytes = 0
            manualUtterance = true
            stopAfterBuffered = false
        }
        iatParts.clear()
        if (!cloudConnected) {
            onRecognitionStatus("AIUI 重连中，临时缓存眼镜音频")
            current.sendMessage(AIUIMessage(AIUIConstant.CMD_START, 0, 0, "", null))
        }
        if (cloudConnected) current.sendMessage(AIUIMessage(AIUIConstant.CMD_WAKEUP, 0, 0, "", null))
        else main.postDelayed(cloudReconnect, 3_000L)
    }

    fun querySkill(text: String) {
        if (agent == null || text.isBlank()) return
        agent?.sendMessage(AIUIMessage(AIUIConstant.CMD_WAKEUP, 0, 0, "", null))
        agent?.sendMessage(AIUIMessage(AIUIConstant.CMD_WRITE, 0, 0,
            "data_type=text", text.toByteArray(Charsets.UTF_8)))
    }

    fun setRecognitionLanguage(language: String) {
        if (language != "中文" && language != "英语") {
            onStatus("AIUI 当前演示仅配置中文、英语语音识别；$language 需开通识别能力")
            return
        }
        val params = JSONObject()
            .put("iat", JSONObject().put("language", recognitionCode(language)).put("accent", "mandarin"))
            .put("attachparams", JSONObject().put("iat_params", iatParams(language).toString()))
        agent?.sendMessage(AIUIMessage(AIUIConstant.CMD_SET_PARAMS, 0, 0, params.toString(), null))
    }

    private fun recognitionCode(language: String) = if (language == "英语") "en-us" else "zh-cn"

    private fun iatParams(language: String) = JSONObject()
        .put("language", recognitionCode(language)).put("accent", "mandarin")
        .put("domain", "sms").put("isFar", "0")

    fun finishUtterance() {
        main.removeCallbacks(cloudReconnect)
        synchronized(pcmLock) {
            if (manualUtterance && !cloudConnected && pendingPcm.isNotEmpty()) {
                stopAfterBuffered = true
                main.postDelayed(cloudReconnect, 100L)
                return
            }
            flushPendingPcmLocked()
            manualUtterance = false
            sendStopWrite()
        }
    }

    private fun sendStopWrite() {
        agent?.sendMessage(AIUIMessage(AIUIConstant.CMD_STOP_WRITE, 0, 0,
            "data_type=audio,sample_rate=16000", null))
    }

    fun speak(text: String, bluetoothName: String?, target: PlaybackTarget) {
        if (agent == null) { onPlaybackStatus("AIUI 未连接，未播报"); return }
        if (text.isBlank()) return
        stopSpeaking()
        val generation = playbackGeneration.get()
        targetBluetoothName = bluetoothName
        playbackTarget = target
        onPlaybackStatus(if (target == PlaybackTarget.GLASSES) "等待眼镜蓝牙媒体连接…" else "准备手机扬声器…")
        val startedAt = SystemClock.uptimeMillis()
        val attempt = object : Runnable {
            override fun run() {
                if (agent == null || generation != playbackGeneration.get()) return
                if (findOutput(target, bluetoothName) != null && cloudConnected) {
                    pendingSpeak = null
                    speaking = true
                    onPlaybackStatus("AIUI 正在合成语音…")
                    val bytes = text.take(1500).toByteArray(Charsets.UTF_8)
                    agent?.sendMessage(AIUIMessage(AIUIConstant.CMD_TTS, AIUIConstant.START, 0,
                        "vcn=xiaoyan,speed=50,volume=80", bytes))
                    main.postDelayed({
                        if (generation == playbackGeneration.get() && speaking && track == null) {
                            speaking = false
                            onPlaybackStatus("AIUI 未返回语音音频，请检查合成服务")
                        }
                    }, 12_000L)
                } else if (SystemClock.uptimeMillis() - startedAt < 15_000L) {
                    if (!cloudConnected) onPlaybackStatus("等待讯飞云端连接…")
                    main.postDelayed(this, 500L)
                } else {
                    pendingSpeak = null
                    if (!cloudConnected) {
                        onStatus("讯飞云端未连接，语音未播报")
                        onPlaybackStatus("讯飞云端未连接，未播报")
                    } else {
                        val device = if (target == PlaybackTarget.GLASSES) "眼镜蓝牙媒体" else "手机扬声器"
                        onStatus("$device 音频不可用，语音未播报")
                        onPlaybackStatus("$device 不可用，未播报")
                    }
                }
            }
        }
        pendingSpeak = attempt
        main.post(attempt)
    }

    fun stopSpeaking() {
        playbackGeneration.incrementAndGet()
        pendingSpeak?.let(main::removeCallbacks)
        pendingSpeak = null
        speaking = false
        agent?.sendMessage(AIUIMessage(AIUIConstant.CMD_TTS, AIUIConstant.CANCEL, 0, "", null))
        playbackExecutor.execute {
            track?.pause(); track?.flush(); track?.release(); track = null
            clearPhoneCommunicationRoute()
        }
    }

    fun stop() {
        stopped = true
        main.removeCallbacks(cloudReconnect)
        stopSpeaking()
        cloudConnected = false
        agent?.sendMessage(AIUIMessage(AIUIConstant.CMD_STOP, 0, 0, "", null))
        agent?.destroy()
        agent = null
        playbackExecutor.shutdown()
    }

    private fun handleEvent(event: AIUIEvent) {
        if (stopped) return
        when (event.eventType) {
            AIUIConstant.EVENT_ERROR -> {
                Log.w("AiuiSpeechEngine", "AIUI event error code=${event.arg1}")
                onStatus("AIUI 错误 ${event.arg1}：${event.info.take(140)}")
                onRecognitionStatus("AIUI 错误 ${event.arg1}")
                if (speaking) onPlaybackStatus("AIUI 合成错误 ${event.arg1}")
            }
            AIUIConstant.EVENT_CONNECTED_TO_SERVER -> {
                cloudConnected = true
                cloudReconnectAttempt = 0
                main.removeCallbacks(cloudReconnect)
                synchronized(pcmLock) {
                    if (manualUtterance)
                        agent?.sendMessage(AIUIMessage(AIUIConstant.CMD_WAKEUP, 0, 0, "", null))
                    flushPendingPcmLocked()
                }
                Log.i("AiuiSpeechEngine", "AIUI cloud connected")
                onStatus("讯飞云端已连接")
                onRecognitionStatus("AIUI 云端已连接，等待讲话")
            }
            AIUIConstant.EVENT_SERVER_DISCONNECTED -> {
                cloudConnected = false
                main.removeCallbacks(cloudReconnect)
                val recording = synchronized(pcmLock) { manualUtterance }
                if (recording)
                    main.postDelayed(cloudReconnect, 1_000L)
                Log.w("AiuiSpeechEngine", "AIUI cloud disconnected")
                if (recording) {
                    onStatus("讯飞云端连接中断，正在重连并缓存音频")
                    onRecognitionStatus("AIUI 重连中，眼镜音频继续缓存")
                } else onRecognitionStatus("AIUI 空闲连接已释放，录音时自动重连")
            }
            AIUIConstant.EVENT_VAD -> if (event.arg1 == 0 && speaking) {
                onPlaybackStatus("检测到新讲话，已打断播报")
                stopSpeaking()
            }
            AIUIConstant.EVENT_RESULT -> parseResult(event)
        }
    }

    private fun parseResult(event: AIUIEvent) {
        try {
            val root = JSONObject(event.info)
            val data = root.optJSONArray("data") ?: return
            for (i in 0 until data.length()) {
                val block = data.optJSONObject(i) ?: continue
                val sub = block.optJSONObject("params")?.optString("sub").orEmpty()
                val contents = block.optJSONArray("content") ?: continue
                for (j in 0 until contents.length()) {
                    val content = contents.optJSONObject(j) ?: continue
                    val cntId = content.optString("cnt_id")
                    val payload = event.data?.getByteArray(cntId)
                    if (payload == null) {
                        Log.w("AiuiSpeechEngine", "AIUI result missing payload for sub=$sub")
                        continue
                    }
                    Log.i("AiuiSpeechEngine", "AIUI result sub=$sub bytes=${payload.size}")
                    if (sub == "tts") {
                        queueAudio(payload, content.optInt("dts", -1) in listOf(2, 3))
                        continue
                    }
                    if (sub == "nlp" || sub == "cbm_semantic") {
                        parseSkill(payload)?.let(onSkill)
                        continue
                    }
                    if (translationMode && sub == "event") {
                        val notice = JSONObject(String(payload, Charsets.UTF_8)).optJSONObject("event")
                        val detail = when (val info = notice?.opt("text")) {
                            is JSONObject -> info
                            is String -> if (info.trimStart().startsWith("{")) JSONObject(info) else null
                            else -> null
                        }
                        if (detail?.optString("type") == "Vad" && detail.optString("key") == "Silence") {
                            main.post { if (!stopped) onSilence() }
                        }
                        continue
                    }
                    if (sub != "iat") continue
                    val json = JSONObject(String(payload, Charsets.UTF_8))
                    val envelope = json.optJSONObject("iat")
                    val inner = envelope?.opt("text") ?: json.opt("text")
                    val node = when (inner) {
                        is JSONObject -> inner
                        is String -> if (inner.trimStart().startsWith("{")) JSONObject(inner) else json
                        else -> json
                    }
                    val text = if (node === json && inner is String && !inner.trimStart().startsWith("{"))
                        inner else extractIat(node)
                    val status = envelope?.optInt("status", -1) ?: json.optInt("status", -1)
                    val last = node.optBoolean("ls", false) || status == 2 || status == 3
                    Log.i("AiuiSpeechEngine", "IAT chunk wrapped=${envelope != null} status=$status last=$last chars=${text.length}")
                    val range = node.optJSONArray("rg")
                    if (node.optString("pgs") == "rpl" && range != null && range.length() >= 2) {
                        for (sn in range.optInt(0)..range.optInt(1)) iatParts.remove(sn)
                    }
                    if (text.isNotBlank()) {
                        iatParts[node.optInt("sn", iatParts.size + 1)] = text
                        onRecognitionStatus("AIUI 已返回文字片段，等待完整结果")
                        if (!last) onPartialText(iatParts.values.joinToString("").trim())
                    }
                    if (last) {
                        val finalText = iatParts.values.joinToString("").trim()
                        iatParts.clear()
                        if (finalText.isNotBlank()) {
                            onRecognitionStatus("转写完成，已显示在对话气泡")
                            onText(finalText)
                        }
                    }
                }
            }
        } catch (e: Exception) { Log.w("AiuiSpeechEngine", "Result parse failed", e) }
    }

    private fun parseSkill(payload: ByteArray): AiuiSkillAnswer? {
        val root = JSONObject(String(payload, Charsets.UTF_8))
        val envelope = root.optJSONObject("nlp") ?: root.optJSONObject("cbm_semantic")
        if (envelope != null && envelope.has("status") &&
            envelope.optInt("status") !in listOf(2, 3)) return null
        val result = envelope?.optString("text")?.takeIf { it.startsWith("{") }
            ?.let(::JSONObject) ?: root
        val intent = result.optJSONObject("intent") ?: result
        if (intent.has("rc") && intent.optInt("rc") != 0) return null
        val answer = intent.optJSONObject("answer")?.optString("text").orEmpty()
        if (answer.isBlank()) return null
        val category = intent.optString("category").ifBlank { intent.optString("service") }
        val query = intent.optString("text")
        return AiuiSkillAnswer(query, category, answer)
    }

    private fun extractIat(json: JSONObject): String {
        val direct = json.opt("text")
        if (direct is String && direct.isNotBlank()) return direct
        val node = if (direct is JSONObject) direct else json
        val ws = node.optJSONArray("ws") ?: node.optJSONObject("result")?.optJSONArray("ws")
        if (ws != null) {
            val words = StringBuilder()
            for (i in 0 until ws.length()) {
                val cw = ws.optJSONObject(i)?.optJSONArray("cw")?.optJSONObject(0)
                words.append(cw?.optString("w").orEmpty())
            }
            return words.toString()
        }
        return json.optString("answer")
    }

    private fun queueAudio(pcm: ByteArray, lastChunk: Boolean) {
        if (pcm.isEmpty() || !speaking) return
        val generation = playbackGeneration.get()
        playbackExecutor.execute {
            if (!speaking || generation != playbackGeneration.get()) return@execute
            try {
                val player = track ?: run {
                    var created = createTrack() ?: return@execute
                    var routed = waitForRoute(created, generation)
                    if (!routeMatches(routed, created) && playbackTarget == PlaybackTarget.PHONE &&
                        speaking && generation == playbackGeneration.get()) {
                        Log.w("AiuiSpeechEngine", "Media speaker route unavailable; trying communication speaker")
                        created.pause(); created.flush(); created.release()
                        created = createTrack(forcePhoneCommunication = true) ?: return@execute
                        routed = waitForRoute(created, generation)
                    }
                    if (!speaking || generation != playbackGeneration.get() || !routeMatches(routed, created)) {
                        Log.w("AiuiSpeechEngine", "TTS route mismatch: actual=${routed?.type}, preferred=${created.preferredDevice?.type}")
                        created.pause(); created.flush(); created.release()
                        clearPhoneCommunicationRoute()
                        speaking = false
                        onStatus("音频未路由到指定设备，语音未播报")
                        onPlaybackStatus("播放设备不匹配，未播报")
                        return@execute
                    }
                    track = created
                    val routeName = if (playbackTarget == PlaybackTarget.GLASSES) "眼镜蓝牙" else "手机扬声器"
                    onStatus("语音正在通过$routeName 播放")
                    val volumeHint = if (playbackTarget == PlaybackTarget.PHONE) {
                        val stream = if (phoneCommunicationRoute) AudioManager.STREAM_VOICE_CALL
                            else AudioManager.STREAM_MUSIC
                        ensureAudiblePhoneVolume(stream)
                    } else ""
                    onPlaybackStatus("正在通过$routeName 播报$volumeHint")
                    Log.i("AiuiSpeechEngine", "TTS routed to $routeName output type=${routed?.type}")
                    created
                }
                val written = player.write(pcm, 0, pcm.size)
                if (written <= 0) error("AudioTrack 写入失败：$written")
                if (lastChunk && generation == playbackGeneration.get()) {
                    Thread.sleep(350)
                    if (generation == playbackGeneration.get()) {
                        track?.stop(); track?.release(); track = null
                        clearPhoneCommunicationRoute()
                        speaking = false
                        onPlaybackStatus("播报完成")
                    }
                }
            } catch (e: Exception) {
                clearPhoneCommunicationRoute()
                Log.w("AiuiSpeechEngine", "TTS playback failed", e)
                onStatus("语音播报失败：${e.message}")
                onPlaybackStatus("语音播报失败：${e.message}")
            }
        }
    }

    private fun isBluetoothOutput(device: AudioDeviceInfo): Boolean =
        device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            (Build.VERSION.SDK_INT >= 31 && device.type == AudioDeviceInfo.TYPE_BLE_HEADSET)

    private fun matchesTarget(device: AudioDeviceInfo, target: PlaybackTarget): Boolean =
        if (target == PlaybackTarget.GLASSES) isBluetoothOutput(device)
        else device.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER

    private fun routeMatches(actual: AudioDeviceInfo?, player: AudioTrack): Boolean =
        actual != null && matchesTarget(actual, playbackTarget) &&
            (playbackTarget == PlaybackTarget.PHONE || actual.id == player.preferredDevice?.id)

    private fun waitForRoute(player: AudioTrack, generation: Long): AudioDeviceInfo? {
        // The route is available only after playback starts; prime it with silence.
        player.write(ByteArray(3200), 0, 3200)
        player.play()
        var routed = player.routedDevice
        repeat(20) {
            if (!speaking || generation != playbackGeneration.get() || routeMatches(routed, player))
                return routed
            player.write(ByteArray(1600), 0, 1600)
            Thread.sleep(50)
            routed = player.routedDevice
        }
        return routed
    }

    private fun clearPhoneCommunicationRoute() {
        restorePhoneVolume()
        if (!phoneCommunicationRoute) return
        if (Build.VERSION.SDK_INT >= 31) audioManager.clearCommunicationDevice()
        else {
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = false
        }
        phoneCommunicationRoute = false
    }

    private fun ensureAudiblePhoneVolume(stream: Int): String {
        val maximum = audioManager.getStreamMaxVolume(stream)
        val current = audioManager.getStreamVolume(stream)
        if (maximum > 0 && current < (maximum * 0.25f).toInt().coerceAtLeast(1)) {
            val target = (maximum * 0.55f).toInt().coerceAtLeast(2).coerceAtMost(maximum)
            try {
                audioManager.setStreamVolume(stream, target, 0)
                val actual = audioManager.getStreamVolume(stream)
                if (actual == target) {
                    boostedStream = stream
                    originalVolume = current
                    boostedVolume = target
                }
            } catch (e: Exception) { Log.w("AiuiSpeechEngine", "Could not raise phone TTS volume", e) }
        }
        return " · 音量 ${audioManager.getStreamVolume(stream)}/$maximum"
    }

    private fun restorePhoneVolume() {
        val stream = boostedStream ?: return
        boostedStream = null
        try {
            if (audioManager.getStreamVolume(stream) == boostedVolume)
                audioManager.setStreamVolume(stream, originalVolume, 0)
        } catch (e: Exception) { Log.w("AiuiSpeechEngine", "Could not restore phone volume", e) }
    }

    private fun findOutput(target: PlaybackTarget, bluetoothName: String?): AudioDeviceInfo? =
        if (target == PlaybackTarget.GLASSES) findBluetoothOutput(bluetoothName)
        else (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager)
            .getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

    private fun findBluetoothOutput(expectedName: String?): AudioDeviceInfo? {
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val outputs = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter(::isBluetoothOutput)
        if (outputs.size == 1) return outputs.first()
        val name = expectedName?.trim().orEmpty()
        return outputs.firstOrNull { name.isNotEmpty() &&
            it.productName.toString().contains(name, ignoreCase = true) }
    }

    private fun createTrack(forcePhoneCommunication: Boolean = false): AudioTrack? {
        val output = findOutput(playbackTarget, targetBluetoothName) ?: run {
            speaking = false
            onStatus("目标音频设备不可用，语音未播报")
            onPlaybackStatus("目标音频设备不可用，未播报")
            return null
        }
        if (forcePhoneCommunication && playbackTarget == PlaybackTarget.PHONE) {
            val selected = if (Build.VERSION.SDK_INT >= 31) {
                val speaker = audioManager.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                }
                speaker != null && audioManager.setCommunicationDevice(speaker)
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = true
                true
            }
            if (!selected) {
                speaking = false
                onPlaybackStatus("手机扬声器路由不可用，未播报")
                return null
            }
            phoneCommunicationRoute = true
        }
        val min = AudioTrack.getMinBufferSize(16000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val player = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(if (forcePhoneCommunication)
                AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(16000)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(min, 8192))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        player.setVolume(1f)
        if (!player.setPreferredDevice(output)) {
            player.release()
            clearPhoneCommunicationRoute()
            speaking = false
            onStatus("无法选择目标音频设备，语音未播报")
            onPlaybackStatus("无法选择目标音频设备，未播报")
            return null
        }
        return player
    }
}

data class AiuiSkillAnswer(val query: String, val category: String, val text: String)
