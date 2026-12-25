package com.example.glassdemo.demo

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ActivityCompat
import com.antgroup.glasses.nearsome.api.INSMSCallback
import com.antgroup.glasses.nearsome.api.NSMSApi
import com.antgroup.glasses.nearsome.constant.ConnectState
import com.antgroup.glasses.nearsome.constant.ErrorCode
import com.antgroup.glasses.nearsome.nsms.BizEvent
import com.antgroup.glasses.nearsome.nsms.DeviceType
import com.antgroup.glasses.nearsome.nsms.pb.GpassBusinessMessage
import com.example.glassdemo.pb.devicecontrol.DeviceControlPayload
import com.example.glassdemo.pb.lightapp.LightAppRequests
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

/** Keeps the glasses link and AIUI session alive while the UI is in the background. */
class GlassAssistantService : Service() {
    companion object {
        const val ACTION_STOP = "com.example.glassdemo.demo.STOP"
        @Volatile var instance: GlassAssistantService? = null; private set
    }

    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val photoExecutor = Executors.newSingleThreadExecutor()
    private val pcmFeedExecutor = Executors.newSingleThreadExecutor()
    private val pcmFeedLock = Any()
    private val queuedPcmBytes = AtomicInteger(0)
    private var pcmWindowStartedAt = 0L
    private var pcmWindowBytes = 0L
    private var pcmTotalBytes = 0L
    private var lastSdkPcmAt = 0L
    private var maxSdkPcmGapMs = 0L
    private var lastPcmQueueWarningAt = 0L
    private var lastAudioCallbackErrorAt = 0L
    private lateinit var settings: DemoSettings
    private lateinit var knowledge: KnowledgeBase
    private var speech: AiuiSpeechEngine? = null
    private val audioManager by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = updateBluetoothAudio()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = updateBluetoothAudio()
    }
    private var connectedId: String? = null
    private var waitingForButtonTest = false
    private val buttonTestTimeout = Runnable {
        waitingForButtonTest = false
        DemoHub.detail("未收到眼镜按键事件，请重新测试")
    }
    @Volatile private var glassAudioSeen = false
    @Volatile private var nonPcmAudioSeen = false
    private var pcmFrames = 0L
    private var lastPcmReportAt = 0L
    @Volatile private var glassCaptureActive = false
    private var glassCaptureStartedAt = 0L
    private val clipRecorder by lazy { PcmClipRecorder(this) }
    @Volatile private var translationGlassCaptureActive = false
    private var translationCaptureStartedAt = 0L
    private val translationRecorder by lazy { PcmClipRecorder(this) }
    private data class TranslationTurn(val bubbleId: Long, val fromPhone: Boolean,
                                       val sourceLanguage: String, val targetLanguage: String)
    private var pendingTranslationTurn: TranslationTurn? = null
    private var earlyTranslationTranscript: String? = null
    private val translationTimeout = Runnable {
        endUnrecognizedTranslation("识别超时，请检查网络后重试")
    }
    private fun onTranslationSilence() {
        val turn = pendingTranslationTurn ?: return
        val device = if (turn.fromPhone) "手机" else "眼镜"
        endUnrecognizedTranslation("未听清，请靠近${device}麦克风重试")
    }
    private data class VoiceTurn(val module: DemoModule, val bubbleId: Long, val durationMs: Long,
                                 val agentId: String?)
    private var pendingVoiceTurn: VoiceTurn? = null
    private var earlyVoiceTranscript: String? = null
    private val voiceTimeout = Runnable {
        pendingVoiceTurn?.let {
            DemoHub.updateBubble(it.module, it.bubbleId,
                DemoHub.voiceBubbleText(it.durationMs, "暂未识别到文字，点语音可播放"),
                agentId = it.agentId)
            DemoHub.recognitionStatus("AIUI 暂未返回文字，可重试")
            pendingVoiceTurn = null
        }
    }
    private var lastConnectedId: String? = null
    private var reconnectAttempts = 0
    private var reconnectScanning = false
    private var reconnectConnecting = false
    private val reconnectDelays = longArrayOf(2_000L, 5_000L, 10_000L)
    private val reconnectTimeout = Runnable {
        if (started && connectedId == null) scheduleReconnect()
    }
    private val reconnectTask = Runnable {
        if (!started || connectedId != null || lastConnectedId == null) return@Runnable
        reconnectScanning = true
        DemoHub.connection("正在重新搜索眼镜（$reconnectAttempts/${reconnectDelays.size}）…")
        try {
            val result = NSMSApi.shared.startScan()
            if (result == ErrorCode.SUCCESS) main.postDelayed(reconnectTimeout, 12_000L)
            else { reconnectScanning = false; scheduleReconnect() }
        } catch (e: Exception) {
            reconnectScanning = false
            Log.w("GlassAssistant", "Reconnect scan failed", e)
            scheduleReconnect()
        }
    }
    private val found = linkedMapOf<String, String>()
    private val history = mutableMapOf<DemoModule, MutableList<ModelClient.Message>>()
    private data class SkillTurn(val text: String, val replyId: Long, val fallback: Runnable)
    private var pendingSkill: SkillTurn? = null
    private var navigationBubbleId: Long? = null
    private var lastNavigationInstruction = ""
    private var earlySkill: Pair<AiuiSkillAnswer, Long>? = null
    private val meeting = StringBuilder()
    private var phoneRecorder: AudioRecord? = null
    private var phoneThread: Thread? = null
    private val phoneCapturing = AtomicBoolean(false)
    @Volatile private var waitingPhoneResult = false
    private var started = false
    @Volatile private var meetingActive = false
    @Volatile private var meetingStopping = false
    private val pendingMeetingPhotos = AtomicInteger(0)
    private data class VisionTurn(val question: String, val replyId: Long)
    @Volatile private var pendingVision: VisionTurn? = null
    private var visionInFlight = false
    private val visionTimeout = Runnable {
        val turn = pendingVision ?: return@Runnable
        pendingVision = null
        visionInFlight = false
        DemoHub.updateBubble(DemoModule.CHAT, turn.replyId, "眼镜拍照超时，请重试")
        DemoHub.detail("眼镜未返回照片，请检查连接")
    }
    private data class AgentVisionTurn(val question: String, val replyId: Long, val agentId: String?)
    @Volatile private var pendingAgentVision: AgentVisionTurn? = null
    @Volatile private var agentVisionInFlight = false
    private val agentVisionTimeout = Runnable {
        val turn = pendingAgentVision ?: return@Runnable
        pendingAgentVision = null
        agentVisionInFlight = false
        DemoHub.updateBubble(DemoModule.POWER, turn.replyId, "眼镜拍照超时，请重试", agentId = turn.agentId)
        DemoHub.detail("眼镜未返回照片，请检查连接")
    }
    private val agentPhotoCommand = byteArrayOf(0x08, 0x09, 0x32, 0x0A, 0x6A, 0x08,
        0x08, 0x80.toByte(), 0x05, 0x10, 0xE0.toByte(), 0x03, 0x18, 0x32)
    // 手机端独立「拍照」按钮随照片一起发出的文字，热量管家据此按记录意图识图。
    private val agentPhotoQuestion = "拍张照，帮我记一下这份食物"
    private val restoreGlassLanguage = Runnable {
        waitingPhoneResult = false
        speech?.setRecognitionLanguage(if (DemoHub.module == DemoModule.TRANSLATE) DemoHub.languageB else "中文")
    }
    private val finishMeeting = Runnable {
        meetingStopping = false
        summarizeMeeting()
    }

    private val callback = object : INSMSCallback {
        override fun onDeviceFound(deviceId: String, deviceName: String, deviceType: DeviceType) {
            if (deviceType != DeviceType.GLASS) return
            main.post {
                found[deviceId] = deviceName.ifBlank { "AI眼镜" }
                DemoHub.devices(found.map { it.key to it.value })
                if (reconnectScanning && deviceId.equals(lastConnectedId, ignoreCase = true)) {
                    reconnectScanning = false
                    reconnectConnecting = true
                    main.removeCallbacks(reconnectTimeout)
                    try { NSMSApi.shared.stopScan() } catch (_: Exception) { }
                    DemoHub.connection("已找到眼镜，正在自动重连…")
                    try {
                        val result = NSMSApi.shared.connectDevice(deviceId, DeviceType.GLASS)
                        if (result == ErrorCode.SUCCESS) main.postDelayed(reconnectTimeout, 15_000L)
                        else scheduleReconnect()
                    } catch (e: Exception) {
                        Log.w("GlassAssistant", "Reconnect request failed", e)
                        scheduleReconnect()
                    }
                }
            }
        }
        override fun onScanBegin() { DemoHub.connection("正在搜索眼镜…") }
        override fun onScanFinished() {
            main.post {
                if (connectedId != null) return@post
                if (reconnectScanning) { reconnectScanning = false; scheduleReconnect() }
                else if (reconnectConnecting) Unit
                else DemoHub.connection("搜索完成，请选择眼镜")
            }
        }
        override fun onConnectionStateChanged(errCode: Int, deviceId: String,
                                              deviceType: DeviceType, state: ConnectState) {
            if (deviceType != DeviceType.GLASS) return
            main.post {
                Log.i("GlassAssistant", "NSMS link state=$state err=$errCode")
                if (connectedId != null && !deviceId.equals(connectedId, ignoreCase = true)) return@post
                if (errCode != 0) {
                    connectedId = null
                    cancelButtonTest()
                    if (deviceId.equals(lastConnectedId, ignoreCase = true)) scheduleReconnect()
                    else DemoHub.connection("眼镜连接异常：$errCode，请重新搜索连接")
                    return@post
                }
                when (state) {
                    ConnectState.CONNECTED -> {
                        connectedId = deviceId
                        glassAudioSeen = false
                        nonPcmAudioSeen = false
                        resetPcmProbe()
                        lastConnectedId = deviceId
                        getSharedPreferences("eye_link", MODE_PRIVATE).edit()
                            .putString("last_device_id", deviceId).apply()
                        cancelReconnect()
                        DemoHub.connection("眼镜已连接 · ${found[deviceId] ?: deviceId}")
                        if (meetingActive) sendRecordControl(true)
                        DemoHub.selectedScene?.let { enterGlassScene(it) }
                    }
                    ConnectState.DISCONNECTED -> {
                        if (glassCaptureActive) stopGlassesSpeech()
                        if (translationGlassCaptureActive) stopTranslationGlassesSpeech()
                        if (meetingActive) stopMeeting()
                        connectedId = null
                        cancelButtonTest()
                        glassAudioSeen = false
                        DemoHub.resetPcm()
                        if (deviceId.equals(lastConnectedId, ignoreCase = true)) scheduleReconnect()
                        else DemoHub.connection("眼镜已断开，请重新搜索")
                    }
                    ConnectState.CONNECTING -> DemoHub.connection("正在连接眼镜…")
                    else -> Unit
                }
            }
        }
        override fun onAudioDataReceived(result: Int, isPcm: Boolean, data: ByteArray?) {
            if (result != ErrorCode.SUCCESS.code || data == null || data.isEmpty()) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastAudioCallbackErrorAt > 2_000L) {
                    lastAudioCallbackErrorAt = now
                    Log.w("GlassAssistant", "Audio callback skipped result=$result bytes=${data?.size ?: 0}")
                }
                return
            }
            if (!isPcm) {
                if (!nonPcmAudioSeen) {
                    nonPcmAudioSeen = true
                    Log.w("GlassAssistant", "Glasses SDK audio is not PCM")
                    DemoHub.detail("眼镜返回非 PCM 音频，当前 AIUI 识别需 PCM")
                }
                return
            }
            val pcm = data.copyOf()
            synchronized(pcmFeedLock) {
                val module = DemoHub.module
                if (phoneCapturing.get() || waitingPhoneResult) return
                if ((module == DemoModule.CHAT || module == DemoModule.ASSISTANT ||
                        module == DemoModule.POWER) &&
                    !glassCaptureActive) return
                if (module == DemoModule.TRANSLATE && !translationGlassCaptureActive) return
                if (module == DemoModule.MEETING && !meetingActive) return
                if (module == DemoModule.CHAT || module == DemoModule.ASSISTANT ||
                    module == DemoModule.POWER)
                    clipRecorder.append(pcm)
                if (module == DemoModule.TRANSLATE) translationRecorder.append(pcm)
                pcmFrames++
                pcmTotalBytes += pcm.size
                val now = SystemClock.elapsedRealtime()
                if (lastSdkPcmAt > 0) maxSdkPcmGapMs = maxOf(maxSdkPcmGapMs, now - lastSdkPcmAt)
                lastSdkPcmAt = now
                if (pcmWindowStartedAt == 0L) pcmWindowStartedAt = now
                pcmWindowBytes += pcm.size
                if (now - pcmWindowStartedAt >= 2_000L) {
                    Log.i("GlassAssistant", "PCM callback module=$module bytes=$pcmWindowBytes " +
                        "windowMs=${now - pcmWindowStartedAt} maxGapMs=$maxSdkPcmGapMs " +
                        "queuedBytes=${queuedPcmBytes.get()}")
                    pcmWindowStartedAt = now
                    pcmWindowBytes = 0L
                    maxSdkPcmGapMs = 0L
                }
                if (now - lastPcmReportAt >= 100L) {
                    lastPcmReportAt = now
                    DemoHub.pcm(pcmLevel(pcm), pcmFrames,
                        pcmTotalBytes * 1000 / 32_000)
                }
                if (!glassAudioSeen) {
                    glassAudioSeen = true
                    Log.i("GlassAssistant", "Glasses SDK PCM audio received")
                    DemoHub.detail("已收到眼镜 SDK 音频，正在送往 AIUI")
                }
                enqueuePcm(pcm, speech)
            }
        }
        override fun onReceivedData(result: Int, bizcode: Int, data: ByteArray?) {
            if (bizcode == BizEvent.BIZ_CODE_LIGHTAPP)
                Log.i("GlassDisplay", "reply result=$result bytes=${data?.size ?: 0}")
            if (bizcode == BizEvent.BIZ_CODE_DEVICE_CONTROL && result == ErrorCode.SUCCESS.code &&
                data != null && (pendingMeetingPhotos.get() > 0 || pendingVision != null ||
                    pendingAgentVision != null)) {
                photoExecutor.execute {
                    try {
                        val photo = DeviceControlPayload.photoFrom(GpassBusinessMessage.fromProtoBytes(data))
                        if (photo != null) {
                            val vision = pendingVision
                            if (vision != null) {
                                val directory = File(filesDir, "vision_photos").apply { mkdirs() }
                                val suffix = if (photo.format.contains("png", true)) ".png" else ".jpg"
                                val file = File.createTempFile("view_", suffix, directory)
                                file.writeBytes(photo.imageData)
                                main.post {
                                    if (pendingVision == vision) {
                                        pendingVision = null
                                        main.removeCallbacks(visionTimeout)
                                        DemoHub.setBubbleImage(DemoModule.CHAT, vision.replyId, file.absolutePath)
                                        analyzeVisionPhoto(vision, photo.imageData, photo.format)
                                    }
                                }
                                return@execute
                            }
                            val agentVision = pendingAgentVision
                            if (agentVision != null) {
                                val directory = File(filesDir, "agent_photos").apply { mkdirs() }
                                val suffix = if (photo.format.contains("png", true)) ".png" else ".jpg"
                                val file = File.createTempFile("agent_", suffix, directory)
                                file.writeBytes(photo.imageData)
                                main.post {
                                    if (pendingAgentVision == agentVision) {
                                        pendingAgentVision = null
                                        main.removeCallbacks(agentVisionTimeout)
                                        DemoHub.setBubbleImage(DemoModule.POWER, agentVision.replyId,
                                            file.absolutePath, agentId = agentVision.agentId)
                                        analyzeAgentVisionPhoto(agentVision, photo.imageData, photo.format)
                                    }
                                }
                                return@execute
                            }
                            if (pendingMeetingPhotos.getAndUpdate { (it - 1).coerceAtLeast(0) } <= 0)
                                return@execute
                            val directory = File(filesDir, "meeting_photos").apply { mkdirs() }
                            val suffix = if (photo.format.contains("png", true)) ".png" else ".jpg"
                            val file = File.createTempFile("material_", suffix, directory)
                            file.writeBytes(photo.imageData)
                            val time = meetingTime()
                            DemoHub.addMeetingPhoto(time, file.absolutePath)
                            DemoHub.detail("$time 会议材料照片已加入详细记录")
                            main.post {
                                if (DemoHub.module == DemoModule.MEETING)
                                    display("$time 会议材料已拍照并加入会议记录")
                            }
                        }
                    } catch (e: Exception) { Log.w("GlassAssistant", "Glasses photo parse failed", e) }
                }
            }
            if (bizcode == BizEvent.BIZ_CODE_PHY_BTN_EVT && result == ErrorCode.SUCCESS.code) {
                val event = "眼镜按键：${data?.toString(Charsets.UTF_8)?.take(100).orEmpty()}"
                main.post {
                    if (instance !== this@GlassAssistantService) return@post
                    if (waitingForButtonTest) {
                        cancelButtonTest()
                        sendGlassPage(DemoHub.module, "按键已收到",
                            "$event\n已提交按键确认文字", title = "")
                    } else {
                        DemoHub.detail(event)
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        settings = DemoSettings(this)
        knowledge = KnowledgeBase(this)
        lastConnectedId = getSharedPreferences("eye_link", MODE_PRIVATE).getString("last_device_id", null)
        audioManager.registerAudioDeviceCallback(audioDeviceCallback, main)
        updateBluetoothAudio()
    }

    private fun updateBluetoothAudio() {
        val ready = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (android.os.Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        DemoHub.bluetoothAudioReady(ready)
    }

    private fun pcmLevel(data: ByteArray): Float {
        var power = 0.0
        var count = 0
        for (i in 0 until data.size - 1 step 4) {
            val sample = (((data[i + 1].toInt() and 0xff) shl 8) or
                (data[i].toInt() and 0xff)).toShort().toInt()
            power += sample.toDouble() * sample
            count++
        }
        if (count == 0) return 0f
        val rms = sqrt(power / count) / 32768.0
        return sqrt((rms / 0.18).coerceIn(0.0, 1.0)).toFloat()
    }

    private fun resetPcmProbe() = synchronized(pcmFeedLock) {
        pcmFrames = 0L
        lastPcmReportAt = 0L
        pcmWindowStartedAt = 0L
        pcmWindowBytes = 0L
        pcmTotalBytes = 0L
        lastSdkPcmAt = 0L
        maxSdkPcmGapMs = 0L
        DemoHub.resetPcm()
    }

    /** Keep AIUI SDK calls off the glasses SDK's audio callback thread. */
    private fun enqueuePcm(data: ByteArray, engine: AiuiSpeechEngine?) {
        if (engine == null) return
        val frame = data
        val pending = queuedPcmBytes.addAndGet(frame.size)
        if (pending > 1_920_000) {
            queuedPcmBytes.addAndGet(-frame.size)
            val now = SystemClock.elapsedRealtime()
            if (now - lastPcmQueueWarningAt > 2_000L) {
                lastPcmQueueWarningAt = now
                Log.w("GlassAssistant", "AIUI PCM queue exceeded 60 seconds of audio")
                DemoHub.recognitionStatus("AIUI 音频提交积压，原始录音仍在保存")
            }
            return
        }
        try {
            pcmFeedExecutor.execute {
                try { engine.feedPcm(frame) }
                catch (e: Exception) { Log.w("GlassAssistant", "AIUI PCM feed failed", e) }
                finally { queuedPcmBytes.addAndGet(-frame.size) }
            }
        } catch (e: Exception) {
            queuedPcmBytes.addAndGet(-frame.size)
            Log.w("GlassAssistant", "AIUI PCM queue unavailable", e)
        }
    }

    private fun finishPcm(engine: AiuiSpeechEngine?) {
        try { pcmFeedExecutor.execute { engine?.finishUtterance() } }
        catch (e: Exception) { Log.w("GlassAssistant", "AIUI PCM finish failed", e) }
    }

    override fun onBind(intent: Intent?): IBinder = Binder()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        createNotificationChannel()
        startForeground(21, buildNotification())
        if (!started) {
            started = true
            DemoHub.running(true)
            DemoHub.connection("眼镜服务启动中…")
            try {
                NSMSApi.shared.openStandardAdapter(applicationContext, callback)
                DemoHub.connection("服务已开启，请搜索眼镜")
            } catch (e: Exception) { DemoHub.connection("眼镜服务失败：${e.message}") }
            startSpeech()
            if (lastConnectedId != null) scheduleReconnect()
        }
        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel("glass_assistant", "AI眼镜语音服务", NotificationManager.IMPORTANCE_LOW))
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, DemoActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, GlassAssistantService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "glass_assistant")
            .setSmallIcon(com.example.glassdemo.R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(com.example.glassdemo.R.string.app_name) + "正在运行")
            .setContentText("当前模块：${DemoHub.module.title} · 点击打开应用")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "关闭助手", stop).build())
            .setOngoing(true).build()
    }

    fun updateModule(module: DemoModule, agentId: String? = null) {
        val previousModule = DemoHub.module
        interruptSpeechOutput()
        if (glassCaptureActive) stopGlassesSpeech()
        if (translationGlassCaptureActive) stopTranslationGlassesSpeech()
        if (phoneCapturing.get()) stopPhoneSpeech()
        pendingVoiceTurn?.let {
            DemoHub.updateBubble(it.module, it.bubbleId,
                DemoHub.voiceBubbleText(it.durationMs, "已切换场景，请重试"), agentId = it.agentId)
        }
        pendingVoiceTurn = null
        earlyVoiceTranscript = null
        main.removeCallbacks(voiceTimeout)
        if (previousModule == DemoModule.TRANSLATE && module != DemoModule.TRANSLATE) {
            pendingTranslationTurn?.let {
                DemoHub.updateTranslationBubble(it.bubbleId, translation = "已退出翻译场景", pending = false)
            }
            pendingTranslationTurn = null
            earlyTranslationTranscript = null
            main.removeCallbacks(translationTimeout)
            DemoHub.translationBusy(false)
        }
        if (previousModule == DemoModule.MEETING && module != DemoModule.MEETING && meetingActive)
            stopMeeting()
        DemoHub.module(module, agentId)
        if (module == DemoModule.ASSISTANT &&
            (NavigationSync.hasNotificationAccess(this) || NavigationAccessibilityBridge.isEnabled(this)) &&
            !NavigationSync.isActive(this)) NavigationSync.begin(this, "")
        if (module == DemoModule.POWER) resetPcmProbe()
        if (module != DemoModule.ASSISTANT) DemoHub.action(null)
        speech?.setRecognitionLanguage(if (module == DemoModule.TRANSLATE) DemoHub.languageB else "中文")
        if (connectedId != null && !meetingActive) sendRecordControl(false)
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(21, buildNotification())
        enterGlassScene(module)
    }

    fun updateLanguages(a: String, b: String) {
        DemoHub.languages(a, b)
        if (!phoneCapturing.get() && !waitingPhoneResult) speech?.setRecognitionLanguage(b)
        if (DemoHub.selectedScene == DemoModule.TRANSLATE) enterGlassScene(DemoModule.TRANSLATE)
    }

    fun scan() {
        cancelReconnect()
        found.clear(); DemoHub.devices(emptyList())
        try {
            val result = NSMSApi.shared.startScan()
            if (result != ErrorCode.SUCCESS) DemoHub.connection("搜索失败：$result")
        } catch (e: Exception) { DemoHub.connection("搜索失败：${e.message}") }
    }

    fun connect(deviceId: String) {
        if (!found.containsKey(deviceId)) { DemoHub.connection("请先搜索眼镜"); return }
        cancelReconnect()
        try {
            val result = NSMSApi.shared.connectDevice(deviceId, DeviceType.GLASS)
            if (result != ErrorCode.SUCCESS) DemoHub.connection("连接请求失败：$result")
            else DemoHub.connection("正在连接 ${found[deviceId]}")
        } catch (e: Exception) { DemoHub.connection("连接失败：${e.message}") }
    }

    private fun sendRecordControl(open: Boolean): Boolean {
        val id = connectedId ?: return false
        val bytes = if (open) byteArrayOf(0x08, 0x07, 0x32, 0x02, 0x32, 0x00)
            else byteArrayOf(0x08, 0x08, 0x32, 0x02, 0x32, 0x00)
        try {
            val result = NSMSApi.shared.sendData(id, BizEvent.BIZ_CODE_DEVICE_CONTROL, bytes)
            if (result != ErrorCode.SUCCESS) Log.w("GlassAssistant", "Record control failed: $result")
            return result == ErrorCode.SUCCESS
        }
        catch (e: Exception) { Log.w("GlassAssistant", "Record control failed", e); return false }
    }

    fun startGlassesSpeech(): Boolean {
        interruptSpeechOutput()
        if (DemoHub.module !in listOf(DemoModule.CHAT, DemoModule.ASSISTANT,
                DemoModule.POWER) || glassCaptureActive) return false
        if (connectedId == null) {
            DemoHub.recognitionStatus("眼镜未连接，请先连接眼镜")
            return false
        }
        val engine = ensureSpeech("中文") ?: run {
            DemoHub.recognitionStatus("AIUI 未启动，请检查设置")
            return false
        }
        try { clipRecorder.start() } catch (e: Exception) {
            DemoHub.recognitionStatus("录音文件创建失败：${e.message}")
            return false
        }
        glassAudioSeen = false
        earlyVoiceTranscript = null
        resetPcmProbe()
        engine.beginUtterance()
        synchronized(pcmFeedLock) {
            glassCaptureStartedAt = SystemClock.elapsedRealtime()
            glassCaptureActive = true
        }
        DemoHub.glassDraining(false)
        if (!sendRecordControl(true)) {
            synchronized(pcmFeedLock) {
                glassCaptureActive = false
                clipRecorder.discard()
                finishPcm(engine)
            }
            DemoHub.recognitionStatus("眼镜录音开启失败，请重连眼镜")
            return false
        }
        DemoHub.glassRecording(true)
        DemoHub.recognitionStatus("眼镜录音中，松开后转写")
        return true
    }

    fun stopGlassesSpeech() {
        if (!glassCaptureActive) return
        sendRecordControl(false)
        DemoHub.glassRecording(false)
        finishGlassesSpeech()
    }

    private fun finishGlassesSpeech() {
        val clip = synchronized(pcmFeedLock) {
            if (!glassCaptureActive) return
            val expectedMs = (SystemClock.elapsedRealtime() - glassCaptureStartedAt).coerceAtLeast(0L)
            val receivedMs = clipRecorder.durationMs()
            Log.i("GlassAssistant", "Voice submitted expectedMs=$expectedMs " +
                "receivedMs=$receivedMs frames=$pcmFrames")
            glassCaptureActive = false
            val finished = clipRecorder.finish()
            finishPcm(speech)
            finished
        }
        DemoHub.glassDraining(false)
        if (clip == null) {
            DemoHub.recognitionStatus("未收到眼镜 PCM，请重试")
            return
        }
        val previous = pendingVoiceTurn
        if (previous != null) DemoHub.updateBubble(previous.module, previous.bubbleId,
            DemoHub.voiceBubbleText(previous.durationMs, "上一条未完成识别"),
            agentId = previous.agentId)
        main.removeCallbacks(voiceTimeout)
        val module = DemoHub.module
        val agentId = DemoHub.activeAgentId
        pendingVoiceTurn = VoiceTurn(module,
            DemoHub.addVoiceBubble(module, clip.path, clip.durationMs, agentId),
            clip.durationMs, agentId)
        DemoHub.recognitionStatus("录音已发送，等待 AIUI 文字")
        main.postDelayed(voiceTimeout, 12_000L)
        earlyVoiceTranscript?.let {
            earlyVoiceTranscript = null
            routeTranscript(it)
        }
    }

    fun startTranslationGlassesSpeech(): Boolean {
        interruptSpeechOutput()
        if (DemoHub.module != DemoModule.TRANSLATE || DemoHub.translationBusy ||
            translationGlassCaptureActive || phoneCapturing.get()) return false
        if (connectedId == null) { DemoHub.detail("眼镜未连接，请先连接眼镜"); return false }
        val engine = ensureSpeech(DemoHub.languageB) ?: run {
            DemoHub.detail("AIUI 未启动，请检查语音配置"); return false
        }
        try { translationRecorder.start() } catch (e: Exception) {
            DemoHub.detail("眼镜录音文件创建失败：${e.message}"); return false
        }
        engine.setRecognitionLanguage(DemoHub.languageB)
        engine.beginUtterance()
        resetPcmProbe()
        synchronized(pcmFeedLock) {
            translationCaptureStartedAt = SystemClock.elapsedRealtime()
            translationGlassCaptureActive = true
        }
        DemoHub.glassDraining(false)
        if (!sendRecordControl(true)) {
            synchronized(pcmFeedLock) {
                translationGlassCaptureActive = false
                translationRecorder.discard()
                finishPcm(engine)
            }
            DemoHub.detail("眼镜录音开启失败，请重连眼镜")
            return false
        }
        earlyTranslationTranscript = null
        DemoHub.glassRecording(true)
        DemoHub.translationBusy(true)
        DemoHub.detail("B 正在通过眼镜录音，再点一次结束")
        return true
    }

    fun stopTranslationGlassesSpeech() {
        if (!translationGlassCaptureActive) return
        sendRecordControl(false)
        DemoHub.glassRecording(false)
        finishTranslationGlassesSpeech()
    }

    private fun finishTranslationGlassesSpeech() {
        val clip = synchronized(pcmFeedLock) {
            if (!translationGlassCaptureActive) return
            val expectedMs = (SystemClock.elapsedRealtime() - translationCaptureStartedAt)
                .coerceAtLeast(0L)
            val receivedMs = translationRecorder.durationMs()
            Log.i("GlassAssistant", "Translation submitted expectedMs=$expectedMs " +
                "receivedMs=$receivedMs frames=$pcmFrames")
            translationGlassCaptureActive = false
            val finished = translationRecorder.finish()
            finishPcm(speech)
            finished
        }
        DemoHub.glassDraining(false)
        finishTranslationCapture(false, clip)
    }

    private fun finishTranslationCapture(fromPhone: Boolean, clip: PcmClipRecorder.Clip?) {
        if (clip == null) {
            DemoHub.translationBusy(false)
            DemoHub.detail(if (fromPhone) "未收到手机麦克风音频，请重试" else "未收到眼镜 PCM，请重试")
            return
        }
        val source = if (fromPhone) DemoHub.languageA else DemoHub.languageB
        val target = if (fromPhone) DemoHub.languageB else DemoHub.languageA
        val id = DemoHub.addTranslationBubble(fromPhone, clip.path, clip.durationMs, source, target)
        pendingTranslationTurn = TranslationTurn(id, fromPhone, source, target)
        main.removeCallbacks(translationTimeout)
        main.postDelayed(translationTimeout, 18_000L)
        DemoHub.detail("原音已保存，等待 AIUI 识别…")
        earlyTranslationTranscript?.let { transcript ->
            earlyTranslationTranscript = null
            main.post { routeTranscript(transcript) }
        }
    }

    private fun scheduleReconnect() {
        main.removeCallbacks(reconnectTask)
        main.removeCallbacks(reconnectTimeout)
        reconnectScanning = false
        reconnectConnecting = false
        if (!started || connectedId != null || lastConnectedId == null) return
        if (reconnectAttempts >= reconnectDelays.size) {
            DemoHub.connection("眼镜已断开，自动重连未成功，请检查眼镜后手动搜索")
            return
        }
        val delay = reconnectDelays[reconnectAttempts++]
        DemoHub.connection("眼镜已断开，${delay / 1000} 秒后自动重连…")
        main.postDelayed(reconnectTask, delay)
    }

    private fun cancelReconnect() {
        main.removeCallbacks(reconnectTask)
        main.removeCallbacks(reconnectTimeout)
        reconnectScanning = false
        reconnectConnecting = false
        reconnectAttempts = 0
    }

    private fun enterGlassScene(module: DemoModule) {
        val message = when (module) {
            DemoModule.TRANSLATE -> "A 使用手机说${DemoHub.languageA}，眼镜显示${DemoHub.languageB}译文；B 佩戴眼镜说${DemoHub.languageB}，手机显示${DemoHub.languageA}译文。双方轮流讲话。"
            DemoModule.CHAT -> "智能对话已开启。请对眼镜说话，或在手机输入问题。说‘看一下前面有什么’，眼镜会拍照并识别。"
            DemoModule.ASSISTANT -> "手机助手已开启。请说出打电话、导航、短信、闹钟等指令；在手机确认执行。"
            DemoModule.MEETING -> "${module.title}已开启。请在手机点击“开始会议”，眼镜语音会转写并生成纪要。"
            DemoModule.POWER -> "${settings.agent(DemoHub.activeAgentId)?.name ?: "智能体"}已开启。请对眼镜提问，回答会显示在这里。"
        }
        val title = if (module == DemoModule.POWER)
            settings.agent(DemoHub.activeAgentId)?.name ?: module.title else module.title
        sendGlassPage(module, message, "${title}场景请求已提交")
    }

    fun display(text: String) {
        val plain = MarkdownRenderer.plainText(text).trim().take(450)
        sendGlassPage(DemoHub.module, plain,
            "文字已提交到眼镜", title = "")
    }

    fun startButtonTest() {
        if (connectedId == null) {
            DemoHub.detail("请先连接眼镜")
            return
        }
        if (settings.textDisplayPackage.isBlank()) {
            DemoHub.detail("请在设置中配置眼镜文字页面包名")
            return
        }
        waitingForButtonTest = true
        main.removeCallbacks(buttonTestTimeout)
        main.postDelayed(buttonTestTimeout, 15_000L)
        DemoHub.detail("请在 15 秒内操作眼镜按键，等待回传…")
    }

    fun cancelButtonTest() {
        if (!waitingForButtonTest) return
        waitingForButtonTest = false
        main.removeCallbacks(buttonTestTimeout)
        DemoHub.detail("")
    }

    fun displayRawForTest(text: String) {
        val id = connectedId ?: run { DemoHub.detail("眼镜未连接"); return }
        val packageId = settings.textDisplayPackage.trim()
        if (packageId.isEmpty()) { DemoHub.detail("眼镜文字页面包名未配置"); return }
        val openResult = NSMSApi.shared.sendData(id, BizEvent.BIZ_CODE_LIGHTAPP,
            LightAppRequests.route(packageId))
        Log.i("GlassDisplay", "open-only result=$openResult")
        main.postDelayed({ sendGlassPage(DemoHub.module, text,
            "原始文字已提交到眼镜", title = "") }, 800L)
    }

    private fun sendGlassPage(module: DemoModule, text: String, success: String,
                              title: String = module.title) {
        val id = connectedId ?: run { DemoHub.detail("眼镜未连接，已在手机进入${module.title}"); return }
        val packageId = settings.textDisplayPackage.trim()
        if (packageId.isEmpty()) { DemoHub.detail("请在设置中配置眼镜文字页面包名"); return }
        try {
            val json = JSONObject().put("Title", title).put("Text", text)
                .put("Scene", module.name.lowercase()).toString()
            val payload = LightAppRequests.route(packageId,
                page = "pages/index", paramsJson = json)
            val result = NSMSApi.shared.sendData(id, BizEvent.BIZ_CODE_LIGHTAPP, payload)
            Log.i("GlassDisplay", "scene=${module.name} chars=${text.length} result=$result")
            if (result != ErrorCode.SUCCESS) DemoHub.detail("眼镜显示提交失败：$result")
            else DemoHub.detail("$success，请查看近眼屏幕")
        } catch (e: Exception) { DemoHub.detail("眼镜显示失败：${e.message}") }
    }

    fun reloadSpeech(language: String = if (DemoHub.module == DemoModule.TRANSLATE)
        DemoHub.languageB else "中文") { speech?.stop(); speech = null; startSpeech(language) }
    private fun ensureSpeech(language: String): AiuiSpeechEngine? {
        val current = speech
        if (current?.canRecord(DemoHub.module == DemoModule.TRANSLATE) == true) {
            current.setRecognitionLanguage(language)
            return current
        }
        Log.i("GlassAssistant", "Reconnecting AIUI before recording")
        reloadSpeech(language)
        return speech?.takeIf { it.isReady() }
    }
    private fun startSpeech(language: String = if (DemoHub.module == DemoModule.TRANSLATE)
        DemoHub.languageB else "中文") {
        speech = AiuiSpeechEngine(this, settings, initialRecognitionLanguage = language,
            onText = { text -> main.post { routeTranscript(text) } },
            onStatus = DemoHub::detail,
            translationMode = DemoHub.module == DemoModule.TRANSLATE,
            onSilence = ::onTranslationSilence,
            onPartialText = { if (meetingActive) DemoHub.meetingLiveLine(it) },
            onRecognitionStatus = DemoHub::recognitionStatus,
            onPlaybackStatus = DemoHub::playbackStatus,
            onSkill = { answer -> main.post { receiveSkill(answer) } }).also { it.start() }
        speech?.setRecognitionLanguage(language)
    }

    fun startPhoneSpeech() {
        interruptSpeechOutput()
        if (phoneCapturing.get()) return
        val translating = DemoHub.module == DemoModule.TRANSLATE
        if (translating && (DemoHub.translationBusy || translationGlassCaptureActive)) return
        if (speech?.isReady() != true) {
            DemoHub.detail("请先在设置中配置并启动讯飞 AIUI 语音服务")
            return
        }
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            DemoHub.detail("请先允许麦克风权限"); return
        }
        main.removeCallbacks(restoreGlassLanguage)
        val language = if (translating) DemoHub.languageA else "中文"
        ensureSpeech(language)
        if (speech?.isReady() != true) {
            if (translating) translationRecorder.discard()
            DemoHub.detail("AIUI 当前语言识别服务启动失败")
            return
        }
        speech?.stopSpeaking()
        speech?.setRecognitionLanguage(language)
        val size = maxOf(AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT), 3200)
        try {
            if (translating) translationRecorder.start()
            phoneRecorder = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size * 2)
            var phoneMicId: Int? = null
            if (translating) {
                val phoneMic = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
                    ?: error("未找到手机麦克风")
                if (phoneRecorder?.setPreferredDevice(phoneMic) != true)
                    error("无法选择手机麦克风")
                phoneMicId = phoneMic.id
                earlyTranslationTranscript = null
            }
            speech?.beginUtterance()
            phoneRecorder?.startRecording()
            phoneCapturing.set(true)
            waitingPhoneResult = false
            DemoHub.phoneSpeaking(true)
            if (translating) {
                DemoHub.translationBusy(true)
                DemoHub.resetPcm()
            }
            DemoHub.detail("手机正在听你说话，再点一次结束")
            phoneThread = Thread {
                val buffer = ByteArray(size)
                var routeChecked = false
                var frames = 0L
                var receivedBytes = 0L
                var lastLevelAt = 0L
                while (phoneCapturing.get()) {
                    val count = try { phoneRecorder?.read(buffer, 0, buffer.size) ?: break }
                    catch (_: Exception) { break }
                    if (count > 0) {
                        if (translating && !routeChecked) {
                            val actual = phoneRecorder?.routedDevice
                            if (actual != null) {
                                routeChecked = true
                                if (actual.id != phoneMicId) {
                                    main.post {
                                        stopPhoneSpeech()
                                        DemoHub.detail("手机麦克风未成功路由，已停止录音")
                                    }
                                    break
                                }
                            }
                        }
                        val frame = buffer.copyOf(count)
                        if (translating) translationRecorder.append(frame)
                        if (translating) {
                            frames++
                            receivedBytes += count
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastLevelAt >= 100L) {
                                lastLevelAt = now
                                DemoHub.pcm(pcmLevel(frame), frames,
                                    receivedBytes * 1000 / 32_000)
                            }
                        }
                        speech?.feedPcm(frame)
                    }
                }
            }.also { it.start() }
        } catch (e: Exception) {
            phoneRecorder?.release(); phoneRecorder = null
            if (translating) {
                translationRecorder.discard()
                DemoHub.translationBusy(false)
            }
            DemoHub.detail("手机录音失败：${e.message}")
        }
    }

    fun stopPhoneSpeech() {
        if (!phoneCapturing.getAndSet(false)) return
        runCatching { phoneRecorder?.stop() }
        phoneThread?.join(500)
        phoneThread = null
        phoneRecorder?.release(); phoneRecorder = null
        val translating = DemoHub.module == DemoModule.TRANSLATE
        waitingPhoneResult = true
        speech?.finishUtterance()
        main.postDelayed(restoreGlassLanguage, 15_000)
        DemoHub.phoneSpeaking(false)
        if (translating) finishTranslationCapture(true, translationRecorder.finish())
        else DemoHub.detail("正在识别讲话…")
    }

    fun startMeeting() {
        interruptSpeechOutput()
        if (meetingActive) return
        if (meetingStopping || DemoHub.meetingSummary == "正在生成会议纪要…") {
            DemoHub.detail("上一场会议正在收尾，请稍候")
            return
        }
        if (connectedId == null) { DemoHub.detail("眼镜未连接，无法开始会议录音"); return }
        val engine = ensureSpeech("中文") ?: run {
            DemoHub.detail("AIUI 未启动，无法开始会议转写"); return
        }
        engine.setRecognitionLanguage("中文")
        engine.beginUtterance()
        resetPcmProbe()
        synchronized(pcmFeedLock) { meetingActive = true }
        if (!sendRecordControl(true)) {
            synchronized(pcmFeedLock) {
                meetingActive = false
                finishPcm(engine)
            }
            DemoHub.detail("眼镜录音开启失败，请重连眼镜")
            return
        }
        main.removeCallbacks(finishMeeting)
        meetingStopping = false
        meeting.setLength(0)
        pendingMeetingPhotos.set(0)
        DemoHub.resetMeeting()
        DemoHub.meetingRecording(true)
        DemoHub.detail("会议已开始，眼镜录音实时转写中…")
    }

    fun stopMeeting() {
        synchronized(pcmFeedLock) {
            if (!meetingActive) return
            meetingActive = false
            finishPcm(speech)
        }
        meetingStopping = true
        DemoHub.meetingLiveLine("")
        sendRecordControl(false)
        DemoHub.meetingRecording(false)
        DemoHub.meetingSummary("正在生成会议纪要…")
        DemoHub.detail("正在等待最后一段转写并生成纪要…")
        main.postDelayed(finishMeeting, 4000)
    }

    private fun summarizeMeeting() {
        val text = meeting.toString().trim()
        if (text.isEmpty()) {
            DemoHub.meetingSummary("没有收到转写文字，照片和详细记录仍可导出。")
            DemoHub.detail("没有收到转写文字，暂无法生成纪要")
            return
        }
        requestModel(DemoModule.MEETING, listOf(
            ModelClient.Message("system", "请根据录音转写生成简明会议纪要，严格分为：会议摘要、讨论要点、决定事项、待办事项。不要编造不存在的决定。"),
            ModelClient.Message("user", text)
        ), onFinal = { DemoHub.meetingSummary(it); if (DemoHub.module == DemoModule.MEETING) display(it) },
            onError = { DemoHub.meetingSummary("纪要生成失败：$it。详细记录仍可导出。") })
    }

    fun sendText(text: String) { routeTranscript(text.trim(), typed = true) }

    /** 手机端独立拍照按钮：直接让眼镜拍照并发给当前智能体，不依赖语音关键词。 */
    fun sendAgentPhoto() {
        val agentId = DemoHub.activeAgentId
        val profile = settings.agent(agentId)
        if (profile?.vision != true) {
            val message = "当前智能体未开启眼镜拍照，请在设置 → 智能体平台中开启"
            DemoHub.output(message)
            DemoHub.detail(message)
            return
        }
        interruptSpeechOutput()
        answerPowerVision(agentPhotoQuestion, agentId, profile?.name ?: "智能体", ownShown = false)
    }

    fun interruptSpeechOutput() {
        val engine = speech ?: return
        if (engine.isSpeaking()) {
            engine.stopSpeaking()
            DemoHub.playbackStatus("已打断播报，等待新指令")
        }
    }

    fun replayTranslation(id: Long) {
        val bubble = DemoHub.bubbles(DemoModule.TRANSLATE).firstOrNull { it.id == id } ?: return
        val translated = bubble.translationText?.takeIf {
            bubble.translationPlayable && !bubble.pending && it.isNotBlank()
        } ?: return
        speakTranslation(translated, bubble.own)
    }

    private fun translateVoiceTurn(recorded: TranslationTurn, text: String) {
        val hanCount = text.count { it.code in 0x4E00..0x9FFF }
        val latinCount = text.count { it in 'A'..'Z' || it in 'a'..'z' }
        // 仅中英互译按单语原文修正本轮方向。混合语句和数字沿用选择，不改变设备分工。
        val reverse = (recorded.sourceLanguage == "英语" && recorded.targetLanguage == "中文" &&
            hanCount > 0 && latinCount == 0) ||
            (recorded.sourceLanguage == "中文" && recorded.targetLanguage == "英语" &&
                latinCount >= 2 && hanCount == 0)
        val turn = if (reverse) {
            recorded.copy(sourceLanguage = recorded.targetLanguage, targetLanguage = recorded.sourceLanguage)
        } else recorded

        DemoHub.updateTranslationBubble(turn.bubbleId, source = text,
            sourceLanguage = turn.sourceLanguage, targetLanguage = turn.targetLanguage,
            translation = "正在翻译成${turn.targetLanguage}…")
        requestModel(DemoModule.TRANSLATE, listOf(
            ModelClient.Message("system", "你是双向翻译器。请将用户的${turn.sourceLanguage}话语准确翻译为${turn.targetLanguage}，只输出译文，不解释。"),
            ModelClient.Message("user", text)
        ), onFinal = { answer ->
            DemoHub.updateTranslationBubble(turn.bubbleId,
                translation = MarkdownRenderer.plainText(answer), pending = false, playable = true)
            DemoHub.translationBusy(false)
            if (DemoHub.module == DemoModule.TRANSLATE) {
                if (turn.fromPhone) display(answer)
                speakTranslation(answer, turn.fromPhone)
            }
        }, onError = { error ->
            DemoHub.updateTranslationBubble(turn.bubbleId,
                translation = "翻译失败：$error", pending = false)
            DemoHub.translationBusy(false)
        })
    }

    private fun speakTranslation(text: String, fromPhone: Boolean) {
        val clean = MarkdownRenderer.plainText(text)
        if (clean.isBlank()) return
        if (fromPhone) speakOnGlasses(clean)
        else speakOnPhone(clean)
    }

    private fun routeTranscript(text: String, typed: Boolean = false) {
        if (text.isBlank()) return
        DemoHub.input(text)
        if (!typed && DemoHub.module in listOf(DemoModule.CHAT, DemoModule.ASSISTANT,
                DemoModule.POWER) && glassCaptureActive) {
            earlyVoiceTranscript = listOfNotNull(earlyVoiceTranscript, text).joinToString(" ")
            return
        }
        if (!typed && DemoHub.module == DemoModule.TRANSLATE &&
            (translationGlassCaptureActive || phoneCapturing.get())) {
            earlyTranslationTranscript = listOfNotNull(earlyTranslationTranscript, text).joinToString(" ")
            return
        }
        val fromPhone = waitingPhoneResult
        if (fromPhone) {
            waitingPhoneResult = false
            main.removeCallbacks(restoreGlassLanguage)
            speech?.setRecognitionLanguage(if (DemoHub.module == DemoModule.TRANSLATE) DemoHub.languageB else "中文")
        }
        if (meetingStopping) {
            appendMeeting(text)
            main.removeCallbacks(finishMeeting)
            main.postDelayed(finishMeeting, 1500)
            return
        }
        val module = DemoHub.module
        val voice = if (!typed && module in listOf(DemoModule.CHAT, DemoModule.ASSISTANT,
                DemoModule.POWER)) pendingVoiceTurn else null
        if (voice != null) {
            pendingVoiceTurn = null
            main.removeCallbacks(voiceTimeout)
            DemoHub.updateBubble(voice.module, voice.bubbleId,
                DemoHub.voiceBubbleText(voice.durationMs, text), agentId = voice.agentId)
            if (voice.module == DemoModule.CHAT) answerChat(text, typed = false, ownShown = true)
            else if (voice.module == DemoModule.POWER) answerPower(text, ownShown = true)
            else answerAssistant(text, ownShown = true)
            return
        }
        when (module) {
            DemoModule.TRANSLATE -> {
                val turn = pendingTranslationTurn ?: return
                pendingTranslationTurn = null
                main.removeCallbacks(translationTimeout)
                translateVoiceTurn(turn, text)
            }
            DemoModule.CHAT -> answerChat(text, typed)
            DemoModule.POWER -> answerPower(text)
            DemoModule.ASSISTANT -> answerAssistant(text)
            DemoModule.MEETING -> if (meetingActive) appendMeeting(text)
        }
    }

    private fun answerChat(text: String, typed: Boolean, ownShown: Boolean = false) {
        if (isVisionQuestion(text)) {
            answerVision(text, ownShown)
            return
        }
        val retrieved = knowledge.search(text)
        when {
            retrieved.isNotBlank() -> answerWithModel(DemoModule.CHAT, text,
                ownShown = ownShown, retrieved = retrieved)
            settings.aiuiSkillsEnabled && speech?.isReady() == true ->
                askSkill(text, typed, ownShown)
            else -> answerWithModel(DemoModule.CHAT, text,
                ownShown = ownShown, retrieved = "")
        }
    }

    private fun isVisionQuestion(text: String): Boolean {
        val clean = text.replace(Regex("[\\s，。！？、]"), "")
        if (listOf("拍照", "拍张照", "拍一张照片").any(clean::contains)) return true
        val request = listOf("看一下", "看下", "看看", "看一眼", "拍照", "拍张照",
            "拍一张", "识别", "有什么", "是什么", "描述").any(clean::contains)
        val target = listOf("前面", "前方", "眼前", "面前", "周围", "四周", "手上",
            "手里", "手中", "拿着", "这是什么", "这里有什么", "镜头里", "眼镜看到")
            .any(clean::contains)
        return request && target
    }

    private fun answerVision(question: String, ownShown: Boolean) {
        if (!ownShown) DemoHub.addBubble(DemoModule.CHAT, true, "我", "我", question)
        val replyId = DemoHub.addBubble(DemoModule.CHAT, false, "AI", "视觉识别", "准备眼镜拍照…", true)
        val id = connectedId
        val selection = settings.visionModel()
        when {
            id == null -> {
                DemoHub.updateBubble(DemoModule.CHAT, replyId, "眼镜未连接，无法拍照")
                return
            }
            selection == null -> {
                DemoHub.updateBubble(DemoModule.CHAT, replyId,
                    "请在设置 → 模型选择中配置支持图片输入的视觉识别模型")
                return
            }
            visionInFlight -> {
                DemoHub.updateBubble(DemoModule.CHAT, replyId, "上一张照片仍在识别，请稍候")
                return
            }
        }
        visionInFlight = true
        val turn = VisionTurn(question, replyId)
        pendingVision = turn
        val bytes = byteArrayOf(0x08, 0x09, 0x32, 0x0A, 0x6A, 0x08,
            0x08, 0x80.toByte(), 0x05, 0x10, 0xE0.toByte(), 0x03, 0x18, 0x32)
        try {
            val result = NSMSApi.shared.sendData(id, BizEvent.BIZ_CODE_DEVICE_CONTROL, bytes)
            if (result != ErrorCode.SUCCESS) error("眼镜拍照请求失败：$result")
            DemoHub.updateBubble(DemoModule.CHAT, replyId, "眼镜正在拍照，等待照片返回…", true)
            main.postDelayed(visionTimeout, 30_000L)
        } catch (e: Exception) {
            pendingVision = null
            visionInFlight = false
            DemoHub.updateBubble(DemoModule.CHAT, replyId, e.message ?: "眼镜拍照失败")
        }
    }

    private fun analyzeVisionPhoto(turn: VisionTurn, photo: ByteArray, format: String) {
        val selection = settings.visionModel()
        if (selection == null) {
            visionInFlight = false
            DemoHub.updateBubble(DemoModule.CHAT, turn.replyId, "视觉识别模型已移除，请重新配置")
            return
        }
        DemoHub.updateBubble(DemoModule.CHAT, turn.replyId, "照片已收到，正在识别…", true)
        executor.execute {
            try {
                val answer = ModelClient().completeVision(selection.first, selection.second,
                    "用户说：${turn.question}。请根据眼镜拍摄的照片直接回答用户的问题；看不清的部分不要猜测。", photo, format)
                main.post {
                    visionInFlight = false
                    DemoHub.updateBubble(DemoModule.CHAT, turn.replyId, answer, label = "眼镜视觉")
                    history.getOrPut(DemoModule.CHAT) { mutableListOf() }.apply {
                        add(ModelClient.Message("user", turn.question))
                        add(ModelClient.Message("assistant", answer))
                        while (size > 12) removeAt(0)
                    }
                    if (DemoHub.module == DemoModule.CHAT) {
                        display(answer)
                        if (settings.ttsEnabled) speakOnGlasses(answer)
                    }
                }
            } catch (e: Exception) {
                main.post {
                    visionInFlight = false
                    DemoHub.updateBubble(DemoModule.CHAT, turn.replyId,
                        "视觉识别失败：${e.message ?: "请检查模型是否支持图片输入"}")
                }
            }
        }
    }

    private fun answerAssistant(text: String, ownShown: Boolean = false) {
        if (!ownShown) DemoHub.addBubble(DemoModule.ASSISTANT, true, "我", "我", text)
        DemoHub.action(null)
        val replyId = DemoHub.addBubble(DemoModule.ASSISTANT, false, "AI", "手机助手", "正在理解需求…", true)
        val previous = history.getOrPut(DemoModule.ASSISTANT) { mutableListOf() }
        val messages = mutableListOf(ModelClient.Message("system", PhoneIntentPlanner.instruction))
        messages.addAll(previous)
        messages.add(ModelClient.Message("user", text))
        requestModel(DemoModule.ASSISTANT, messages, onFinal = { raw ->
            val plan = PhoneIntentPlanner.parse(raw, text)
            previous.add(ModelClient.Message("user", text))
            previous.add(ModelClient.Message("assistant", raw))
            while (previous.size > 12) previous.removeAt(0)
            DemoHub.updateBubble(DemoModule.ASSISTANT, replyId, plan.reply)
            if (DemoHub.module == DemoModule.ASSISTANT) {
                DemoHub.action(plan.action)
                display(plan.reply)
                speakOnGlasses(plan.reply.substringBefore("\n点击下方按钮"))
            }
        }, onError = { error ->
            val fallback = PhoneIntentParser.parse(text)
            val reply = if (fallback == null) "暂时无法理解：$error" else
                "已识别：${fallback.title}。点击下方按钮在手机上执行。"
            DemoHub.updateBubble(DemoModule.ASSISTANT, replyId, reply)
            if (DemoHub.module == DemoModule.ASSISTANT) {
                DemoHub.action(fallback)
                display(reply)
                speakOnGlasses(reply)
            }
        })
    }

    fun navigationStarted(destination: String) {
        navigationBubbleId = null
        lastNavigationInstruction = ""
        val message = "已搜索目的地：$destination。请在地图中开始导航。"
        DemoHub.addBubble(DemoModule.ASSISTANT, false, "导", "导航提示", message)
        display(message)
    }

    fun onNavigationUpdate(source: String, instruction: String) {
        if (DemoHub.module != DemoModule.ASSISTANT) return
        val message = NavigationCueFormatter.format(instruction)
        if (message.isEmpty()) return
        if (message == lastNavigationInstruction) return
        lastNavigationInstruction = message
        val id = navigationBubbleId
        if (id == null) navigationBubbleId = DemoHub.addBubble(DemoModule.ASSISTANT,
            false, "导", source, message)
        else DemoHub.updateBubble(DemoModule.ASSISTANT, id, message)
        display(message)
    }

    private fun askSkill(text: String, typed: Boolean, ownShown: Boolean = false) {
        pendingSkill?.fallback?.run()
        if (!ownShown) DemoHub.addBubble(DemoModule.CHAT, true, "我", "我", text)
        val replyId = DemoHub.addBubble(DemoModule.CHAT, false, "AI", "智能助手", "正在查询 AIUI 技能…", true)
        val fallback = Runnable {
            if (pendingSkill?.replyId != replyId) return@Runnable
            pendingSkill = null
            DemoHub.updateBubble(DemoModule.CHAT, replyId, "AIUI 未命中，正在查询模型…", true)
            answerWithModel(DemoModule.CHAT, text, replyId)
        }
        pendingSkill = SkillTurn(text, replyId, fallback)
        main.postDelayed(fallback, 4_000L)
        if (typed) speech?.querySkill(text)
        earlySkill?.takeIf { System.currentTimeMillis() - it.second < 4_000L &&
            matchesSkill(it.first.query, text) }?.let { receiveSkill(it.first) }
    }

    private fun receiveSkill(answer: AiuiSkillAnswer) {
        if (!settings.aiuiSkillsEnabled || DemoHub.module != DemoModule.CHAT) return
        val turn = pendingSkill ?: run { earlySkill = answer to System.currentTimeMillis(); return }
        if (!matchesSkill(answer.query, turn.text)) return
        main.removeCallbacks(turn.fallback)
        pendingSkill = null
        earlySkill = null
        val label = answer.category.takeIf { it.isNotBlank() }?.let { "AIUI 技能 · $it" } ?: "AIUI 技能"
        DemoHub.updateBubble(DemoModule.CHAT, turn.replyId, answer.text, avatar = "讯", label = label)
        display(answer.text)
        if (settings.ttsEnabled) speakOnGlasses(answer.text)
    }

    private fun matchesSkill(query: String, text: String): Boolean {
        if (query.isBlank()) return true
        val clean: (String) -> String = { it.filter(Char::isLetterOrDigit).lowercase() }
        return clean(query) == clean(text)
    }

    private fun answerPower(text: String, ownShown: Boolean = false) {
        val agentId = DemoHub.activeAgentId
        val profile = settings.agent(agentId)
        val agentName = profile?.name ?: "智能体"
        if (profile?.vision == true && isAgentPhotoQuestion(text)) {
            answerPowerVision(text, agentId, agentName, ownShown)
            return
        }
        if (!ownShown) DemoHub.addBubble(DemoModule.POWER, true, "我", "我", text,
            agentId = agentId)
        val replyId = DemoHub.addBubble(DemoModule.POWER, false, "AI", agentName,
            "正在思考…", true, agentId)
        val config = settings.agentConfig(agentId)
        if (config == null) {
            val message = "请先创建智能体并填写 API 地址和 Key"
            DemoHub.updateBubble(DemoModule.POWER, replyId, message, agentId = agentId)
            DemoHub.output(message)
            DemoHub.detail(message)
            return
        }
        main.post { interruptSpeechOutput() }
        DemoHub.output("正在咨询智能体…")
        val submittedAt = SystemClock.elapsedRealtime()
        executor.execute {
            val queuedMs = SystemClock.elapsedRealtime() - submittedAt
            try {
                val requestConfig = settings.agentConfig(agentId)
                    ?: error("智能体配置已移除，请重新选择场景")
                val apiStartedAt = SystemClock.elapsedRealtime()
                var firstDeltaMs = -1L
                val reply = DifyAgentClient().chat(requestConfig, text,
                    settings.agentHistory(agentId.orEmpty())) { partial ->
                    if (firstDeltaMs < 0L)
                        firstDeltaMs = SystemClock.elapsedRealtime() - apiStartedAt
                    DemoHub.updateBubble(DemoModule.POWER, replyId, partial,
                        pending = true, agentId = agentId)
                    if (DemoHub.module == DemoModule.POWER &&
                        DemoHub.activeAgentId == agentId) DemoHub.output(partial)
                }
                Log.i("AgentTiming", "queuedMs=$queuedMs firstDeltaMs=$firstDeltaMs " +
                    "apiMs=${SystemClock.elapsedRealtime() - apiStartedAt}")
                settings.saveAgentConversation(requestConfig, reply.conversationId)
                settings.appendAgentTurn(requestConfig.agentId, text, reply.text)
                DemoHub.updateBubble(DemoModule.POWER, replyId, reply.text,
                    agentId = agentId)
                if (DemoHub.module == DemoModule.POWER && DemoHub.activeAgentId == agentId) {
                    DemoHub.output(reply.text)
                    main.post {
                        if (DemoHub.module == DemoModule.POWER &&
                            DemoHub.activeAgentId == agentId) {
                            display(reply.text)
                            if (settings.ttsEnabled) speakOnGlasses(reply.text)
                        }
                    }
                }
            } catch (e: Exception) {
                val message = e.message ?: "智能体平台调用失败"
                DemoHub.updateBubble(DemoModule.POWER, replyId, message, agentId = agentId)
                if (DemoHub.module == DemoModule.POWER && DemoHub.activeAgentId == agentId) {
                    DemoHub.output(message)
                    DemoHub.detail(message)
                    main.post {
                        if (DemoHub.module == DemoModule.POWER &&
                            DemoHub.activeAgentId == agentId) display(message)
                    }
                }
            }
        }
    }

    private fun isAgentPhotoQuestion(text: String): Boolean {
        val clean = text.replace(Regex("[\\s，。！？、,.!?]"), "")
        return listOf("拍照", "拍张", "拍一张", "拍一下", "拍个", "看一下", "看下", "看看",
            "看一眼", "识别", "这是什么", "这份", "这盘", "这碗", "这杯", "面前", "前面",
            "手里", "手上").any(clean::contains)
    }

    private fun answerPowerVision(question: String, agentId: String?, agentName: String,
                                  ownShown: Boolean) {
        if (!ownShown) DemoHub.addBubble(DemoModule.POWER, true, "我", "我", question,
            agentId = agentId)
        val replyId = DemoHub.addBubble(DemoModule.POWER, false, "AI", agentName,
            "准备眼镜拍照…", true, agentId)
        val id = connectedId
        val config = settings.agentConfig(agentId)
        when {
            config == null -> {
                val message = "请先创建智能体并填写 API 地址和 Key"
                DemoHub.updateBubble(DemoModule.POWER, replyId, message, agentId = agentId)
                DemoHub.output(message)
                DemoHub.detail(message)
                return
            }
            id == null -> {
                val message = "眼镜未连接，无法拍照"
                DemoHub.updateBubble(DemoModule.POWER, replyId, message, agentId = agentId)
                DemoHub.output(message)
                DemoHub.detail(message)
                return
            }
            agentVisionInFlight -> {
                val message = "上一张照片仍在处理中，请稍候"
                DemoHub.updateBubble(DemoModule.POWER, replyId, message, agentId = agentId)
                DemoHub.output(message)
                return
            }
        }
        agentVisionInFlight = true
        val turn = AgentVisionTurn(question, replyId, agentId)
        pendingAgentVision = turn
        try {
            val result = NSMSApi.shared.sendData(id, BizEvent.BIZ_CODE_DEVICE_CONTROL, agentPhotoCommand)
            if (result != ErrorCode.SUCCESS) error("眼镜拍照请求失败：$result")
            DemoHub.updateBubble(DemoModule.POWER, replyId, "眼镜正在拍照，等待照片返回…", true,
                agentId = agentId)
            DemoHub.output("眼镜正在拍照，等待照片返回…")
            main.postDelayed(agentVisionTimeout, 30_000L)
        } catch (e: Exception) {
            pendingAgentVision = null
            agentVisionInFlight = false
            val message = e.message ?: "眼镜拍照失败"
            DemoHub.updateBubble(DemoModule.POWER, replyId, message, agentId = agentId)
            DemoHub.output(message)
            DemoHub.detail(message)
        }
    }

    private fun analyzeAgentVisionPhoto(turn: AgentVisionTurn, photo: ByteArray, format: String) {
        main.post { interruptSpeechOutput() }
        DemoHub.updateBubble(DemoModule.POWER, turn.replyId, "照片已收到，正在上传并分析…", true,
            agentId = turn.agentId)
        DemoHub.output("正在上传照片并分析…")
        executor.execute {
            try {
                val requestConfig = settings.agentConfig(turn.agentId)
                    ?: error("智能体配置已移除，请重新选择场景")
                val apiStartedAt = SystemClock.elapsedRealtime()
                val fileId = DifyAgentClient().uploadFile(requestConfig, photo, format)
                var firstDeltaMs = -1L
                val reply = DifyAgentClient().chat(requestConfig, turn.question,
                    settings.agentHistory(turn.agentId.orEmpty()),
                    uploadedFileId = fileId) { partial ->
                    if (firstDeltaMs < 0L)
                        firstDeltaMs = SystemClock.elapsedRealtime() - apiStartedAt
                    DemoHub.updateBubble(DemoModule.POWER, turn.replyId, partial,
                        pending = true, agentId = turn.agentId)
                    if (DemoHub.module == DemoModule.POWER &&
                        DemoHub.activeAgentId == turn.agentId) DemoHub.output(partial)
                }
                Log.i("AgentTiming", "vision firstDeltaMs=$firstDeltaMs " +
                    "apiMs=${SystemClock.elapsedRealtime() - apiStartedAt}")
                settings.saveAgentConversation(requestConfig, reply.conversationId)
                settings.appendAgentTurn(requestConfig.agentId, turn.question, reply.text)
                main.post {
                    agentVisionInFlight = false
                    DemoHub.updateBubble(DemoModule.POWER, turn.replyId, reply.text,
                        agentId = turn.agentId)
                    if (DemoHub.module == DemoModule.POWER &&
                        DemoHub.activeAgentId == turn.agentId) {
                        DemoHub.output(reply.text)
                        display(reply.text)
                        if (settings.ttsEnabled) speakOnGlasses(reply.text)
                    }
                }
            } catch (e: Exception) {
                val message = e.message ?: "智能体平台调用失败"
                main.post {
                    agentVisionInFlight = false
                    DemoHub.updateBubble(DemoModule.POWER, turn.replyId, message,
                        agentId = turn.agentId)
                    if (DemoHub.module == DemoModule.POWER &&
                        DemoHub.activeAgentId == turn.agentId) {
                        DemoHub.output(message)
                        DemoHub.detail(message)
                        display(message)
                    }
                }
            }
        }
    }

    private fun answerWithModel(module: DemoModule, text: String, existingReplyId: Long? = null,
                                ownShown: Boolean = false, retrieved: String? = null) {
        val previous = history.getOrPut(module) { mutableListOf() }
        val reference = retrieved ?: knowledge.search(text)
        val label = if (reference.isNotBlank()) "知识库" else "智能助手"
        val replyId = if (module == DemoModule.CHAT && existingReplyId == null) {
            if (!ownShown) DemoHub.addBubble(module, true, "我", "我", text)
            DemoHub.addBubble(module, false, "AI", label,
                if (reference.isNotBlank()) "正在查阅知识库…" else "正在思考…", true)
        } else existingReplyId
        if (replyId != null && existingReplyId != null) DemoHub.updateBubble(module, replyId,
            if (reference.isNotBlank()) "正在查阅知识库…" else "正在思考…", true, label = label)
        val roleInstruction = if (module == DemoModule.POWER)
            "你是电力知识演示助手。只回答基础电力知识，涉及高压操作或现场作业时提醒由持证人员按规程执行。"
        else "你是简洁的智能问答助手，支持多轮对话。"
        val referenceInstruction = if (reference.isNotBlank())
            "本轮问题已命中本地知识库。优先依据以下资料回答，注明资料名称；资料没有提供的事实不要编造。\n$reference"
        else "本轮问题未命中本地知识库，请直接用大模型知识回答；不要把先前检索的资料误当作本轮依据。"
        val messages = mutableListOf(ModelClient.Message("system",
            "$roleInstruction\n\n$referenceInstruction"))
        messages.addAll(previous)
        messages.add(ModelClient.Message("user", text))
        previous.add(ModelClient.Message("user", text))
        requestModel(module, messages, bubbleId = replyId, onFinal = { answer ->
            previous.add(ModelClient.Message("assistant", answer))
            while (previous.size > 12) previous.removeAt(0)
            if (DemoHub.module == module) {
                display(answer)
                if (settings.ttsEnabled && module == DemoModule.CHAT) speakOnGlasses(answer)
            }
        })
    }

    private fun speakOnGlasses(text: String) {
        val id = connectedId ?: run {
            DemoHub.detail("眼镜未连接，语音未播报")
            DemoHub.playbackStatus("眼镜未连接，未播报")
            return
        }
        if (speech?.isReady() == true && speech?.isCloudConnected() == false) {
            Log.i("GlassAssistant", "Restarting idle AIUI session before TTS")
            reloadSpeech()
        }
        val engine = speech ?: run {
            DemoHub.playbackStatus("AIUI 未启动，未播报")
            return
        }
        engine.speak(MarkdownRenderer.plainText(text), found[id], PlaybackTarget.GLASSES)
    }

    private fun speakOnPhone(text: String) {
        if (speech?.isReady() == true && speech?.isCloudConnected() == false) reloadSpeech()
        val engine = speech ?: run {
            DemoHub.playbackStatus("AIUI 未启动，手机未播报")
            return
        }
        engine.speak(MarkdownRenderer.plainText(text), null, PlaybackTarget.PHONE)
    }

    fun reportActionResult(message: String) {
        DemoHub.addBubble(DemoModule.ASSISTANT, false, "AI", "手机反馈", message)
        display(message)
        speakOnGlasses(message)
    }

    fun testGlassesPlayback() {
        speakOnGlasses("眼镜语音播放测试。如果你听到了这句话，蓝牙播报已连接。")
    }

    private fun appendMeeting(text: String) {
        if (meeting.isNotEmpty()) meeting.append('\n')
        meeting.append(text)
        val time = meetingTime()
        DemoHub.addMeetingLine(time, text)
        if (DemoHub.module == DemoModule.MEETING) display("[$time] $text")
    }

    private fun meetingTime(): String = SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date())

    fun takeMeetingPhoto() {
        val id = connectedId ?: run { DemoHub.detail("眼镜未连接，无法拍照"); return }
        if (!meetingActive) { DemoHub.detail("请先开始会议"); return }
        val bytes = byteArrayOf(0x08, 0x09, 0x32, 0x0A, 0x6A, 0x08,
            0x08, 0x80.toByte(), 0x05, 0x10, 0xE0.toByte(), 0x03, 0x18, 0x32)
        try {
            pendingMeetingPhotos.incrementAndGet()
            val result = NSMSApi.shared.sendData(id, BizEvent.BIZ_CODE_DEVICE_CONTROL, bytes)
            if (result != ErrorCode.SUCCESS) pendingMeetingPhotos.decrementAndGet()
            DemoHub.detail(if (result == ErrorCode.SUCCESS) "已请求眼镜拍照，等待照片返回…"
                else "眼镜拍照请求失败：$result")
        } catch (e: Exception) {
            pendingMeetingPhotos.decrementAndGet()
            DemoHub.detail("眼镜拍照失败：${e.message}")
        }
    }

    private fun requestModel(module: DemoModule, messages: List<ModelClient.Message>,
                             bubbleId: Long? = null,
                             onFinal: (String) -> Unit, onError: (String) -> Unit = {}) {
        val selection = settings.selectedModel(module)
        if (selection == null) {
            val error = "请先在设置中选择模型"
            DemoHub.detail(error)
            if (bubbleId != null) DemoHub.updateBubble(module, bubbleId, error)
            onError(error)
            return
        }
        DemoHub.output("正在生成…")
        executor.execute {
            try {
                var firstDelta = true
                val answer = ModelClient().complete(selection.first, selection.second, messages,
                    onDelta = { partial ->
                        DemoHub.output(partial)
                        if (bubbleId != null) DemoHub.updateBubble(module, bubbleId, partial, true)
                        if (firstDelta && DemoHub.module == module) {
                            firstDelta = false
                            main.post { interruptSpeechOutput() }
                        }
                    })
                DemoHub.output(answer)
                if (bubbleId != null) DemoHub.updateBubble(module, bubbleId, answer)
                main.post { onFinal(answer) }
            } catch (e: Exception) {
                DemoHub.detail("模型调用失败：${e.message}"); DemoHub.output("调用失败")
                if (bubbleId != null) DemoHub.updateBubble(module, bubbleId, "调用失败：${e.message}")
                main.post { onError(e.message ?: "模型调用失败") }
            }
        }
    }

    private fun endUnrecognizedTranslation(reason: String) {
        val turn = pendingTranslationTurn ?: return
        pendingTranslationTurn = null
        main.removeCallbacks(translationTimeout)
        main.removeCallbacks(restoreGlassLanguage)
        if (waitingPhoneResult) restoreGlassLanguage.run()
        DemoHub.updateTranslationBubble(turn.bubbleId, source = reason,
            translation = "请重新录音", pending = false)
        DemoHub.translationBusy(false)
        DemoHub.detail(reason)
    }

    override fun onDestroy() {
        started = false
        cancelButtonTest()
        cancelReconnect()
        audioManager.unregisterAudioDeviceCallback(audioDeviceCallback)
        DemoHub.bluetoothAudioReady(false)
        DemoHub.resetPcm()
        pendingSkill?.let { main.removeCallbacks(it.fallback) }
        pendingSkill = null
        main.removeCallbacks(finishMeeting)
        meetingActive = false
        meetingStopping = false
        DemoHub.meetingRecording(false)
        main.removeCallbacks(restoreGlassLanguage)
        stopPhoneSpeech()
        if (glassCaptureActive) stopGlassesSpeech()
        if (translationGlassCaptureActive) stopTranslationGlassesSpeech()
        main.removeCallbacks(translationTimeout)
        pendingTranslationTurn = null
        earlyTranslationTranscript = null
        translationRecorder.discard()
        DemoHub.translationBusy(false)
        DemoHub.glassRecording(false)
        main.removeCallbacks(voiceTimeout)
        pendingVoiceTurn = null
        main.removeCallbacks(visionTimeout)
        pendingVision = null
        visionInFlight = false
        main.removeCallbacks(agentVisionTimeout)
        pendingAgentVision = null
        agentVisionInFlight = false
        clipRecorder.discard()
        sendRecordControl(false)
        speech?.stop(); speech = null
        try { NSMSApi.shared.closeStandardAdapter() } catch (_: Exception) { }
        pcmFeedExecutor.shutdownNow()
        photoExecutor.shutdownNow()
        executor.shutdownNow()
        instance = null
        DemoHub.running(false)
        DemoHub.connection("助手已关闭")
        DemoHub.detail("")
        super.onDestroy()
    }
}
