package com.example.glassdemo.demo

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Color
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewConfiguration
import android.text.InputType
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.text.method.PasswordTransformationMethod
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.view.inputmethod.InputMethodManager
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.example.glassdemo.R

/** Single-app classroom demo UI. The foreground service owns all long-running hardware work. */
class DemoActivity : AppCompatActivity() {
    private val bg = Color.rgb(245, 250, 249)
    private val ink = Color.rgb(22, 52, 55)
    private val muted = Color.rgb(96, 123, 123)
    private val teal = Color.rgb(20, 125, 121)
    private val pale = Color.rgb(226, 246, 240)
    private val border = Color.rgb(218, 231, 229)
    private val settings by lazy { DemoSettings(this) }
    private val knowledge by lazy { KnowledgeBase(this) }
    private lateinit var root: LinearLayout
    private lateinit var shellHeader: LinearLayout
    private lateinit var pageHeader: LinearLayout
    private lateinit var pageTitle: TextView
    private lateinit var pageSubtitle: TextView
    private lateinit var pageAction: TextView
    private lateinit var body: LinearLayout
    private lateinit var contentScroll: ScrollView
    private lateinit var composerHost: LinearLayout
    private var conversationContainer: LinearLayout? = null
    private val conversationViews = mutableMapOf<Long, TextView>()
    private val conversationRaw = mutableMapOf<Long, String>()
    private val conversationLabels = mutableMapOf<Long, TextView>()
    private val conversationAvatars = mutableMapOf<Long, TextView>()
    private val conversationImages = mutableMapOf<Long, ImageView>()
    private val conversationImagePaths = mutableMapOf<Long, String>()
    private val translationViews = mutableMapOf<Long, TextView>()
    private val translationReplayViews = mutableMapOf<Long, TextView>()
    private var conversationModule: DemoModule? = null
    private var knowledgeExpanded = false
    private var phoneMicButton: Button? = null
    private var glassMicButton: Button? = null
    private var translationPcmStatus: TextView? = null
    private var translationPlaybackStatus: TextView? = null
    private var assistantActionButton: Button? = null
    private var navigationAccessView: TextView? = null
    private var navigationScreenStatusView: TextView? = null
    private var meetingStartButton: Button? = null
    private var meetingEndButton: Button? = null
    private var meetingPhotoButton: Button? = null
    private var meetingPdfButton: Button? = null
    private var meetingTxtButton: Button? = null
    private var meetingRecordContainer: LinearLayout? = null
    private var meetingLiveView: TextView? = null
    private var meetingSummaryView: TextView? = null
    private var renderedMeetingEntries = 0
    private var translationLangA: Spinner? = null
    private var translationLangB: Spinner? = null
    private var lastContentHeight = 0
    private lateinit var settingsButton: Button
    private lateinit var status: TextView
    private var sceneFeedback: TextView? = null
    private var chatAudioStatus: TextView? = null
    private var chatPcmStatus: TextView? = null
    private var pcmMeter: PcmMeterView? = null
    private var inputRecordingOverlay: LinearLayout? = null
    private var inputRecordingMeter: PcmMeterView? = null
    private var inputRecordingLabel: TextView? = null
    private var meetingPcmMeter: PcmMeterView? = null
    private var meetingPcmStatus: TextView? = null
    private var powerPcmMeter: PcmMeterView? = null
    private var powerPcmStatus: TextView? = null
    private var pushToTalkPressed = false
    private var pendingLongPress: Runnable? = null
    private var clipPlayer: MediaPlayer? = null
    private var modelTestRunning = false
    private val audioUiHandler = Handler(Looper.getMainLooper())
    private val audioUiTicker = object : Runnable {
        override fun run() {
            if (screen == Screen.MODULE && DemoHub.module in audioModules) {
                when (DemoHub.module) {
                    DemoModule.TRANSLATE -> updateTranslationAudioPanel()
                    DemoModule.CHAT, DemoModule.ASSISTANT, DemoModule.POWER -> updateAudioPanel()
                    DemoModule.MEETING -> updateMeetingAudioPanel()
                }
                audioUiHandler.postDelayed(this, 250L)
            }
        }
    }
    private val audioModules = listOf(DemoModule.CHAT, DemoModule.ASSISTANT,
        DemoModule.TRANSLATE, DemoModule.MEETING, DemoModule.POWER)
    private lateinit var feedback: TextView
    private lateinit var toggle: Button
    private lateinit var devices: LinearLayout
    private lateinit var inputResult: TextView
    private lateinit var outputResult: TextView
    private lateinit var detailResult: TextView
    private var deviceSignature = ""
    private enum class Screen { HOME, MODULE, SETTINGS, CHAT_SETTINGS }
    private var screen = Screen.HOME
    private var settingsReturnScreen = Screen.HOME
    private var exportText = ""
    private var pendingCallPermissionAction: AssistantAction? = null
    private val hubListener: () -> Unit = { updateUi() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        buildShell()
        requestRuntimePermissions()
    }

    override fun onStart() {
        super.onStart()
        DemoHub.listen(hubListener)
        if (screen == Screen.MODULE && DemoHub.module == DemoModule.ASSISTANT &&
            NavigationAccessibilityBridge.isEnabled(this) && !NavigationSync.isActive(this))
            NavigationSync.begin(this, "")
        if (screen == Screen.MODULE && DemoHub.module in audioModules) startAudioTicker()
    }
    override fun onStop() {
        GlassAssistantService.instance?.cancelButtonTest()
        audioUiHandler.removeCallbacks(audioUiTicker)
        pendingLongPress?.let(audioUiHandler::removeCallbacks)
        pendingLongPress = null
        if (pushToTalkPressed) GlassAssistantService.instance?.stopGlassesSpeech()
        pushToTalkPressed = false
        inputRecordingOverlay?.visibility = View.GONE
        clipPlayer?.release(); clipPlayer = null
        DemoHub.unlisten(hubListener)
        super.onStop()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        when (screen) {
            Screen.HOME -> super.onBackPressed()
            Screen.MODULE -> showScreen(Screen.HOME)
            Screen.SETTINGS -> showScreen(settingsReturnScreen)
            Screen.CHAT_SETTINGS -> showScreen(Screen.MODULE)
        }
    }

    private fun requestRuntimePermissions() {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 31) {
            needed += Manifest.permission.BLUETOOTH_SCAN
            needed += Manifest.permission.BLUETOOTH_CONNECT
        } else needed += Manifest.permission.ACCESS_FINE_LOCATION
        if (Build.VERSION.SDK_INT >= 33) needed += Manifest.permission.POST_NOTIFICATIONS
        val missing = needed.filter { ActivityCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) ActivityCompat.requestPermissions(this, missing.toTypedArray(), 70)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>,
                                            grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != 71) return
        val action = pendingCallPermissionAction ?: return
        pendingCallPermissionAction = null
        if (DemoHub.pendingAction != action) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED)
            executeAssistantAction(action)
        else reportAssistantActionFeedback("未授予电话权限，无法直接拨打")
    }

    private fun buildShell() {
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        setContentView(root)
        shellHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(9), dp(16), dp(9))
            setBackgroundColor(Color.WHITE)
        }
        root.addView(shellHeader)
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            background = round(teal, 12f)
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        shellHeader.addView(icon, LinearLayout.LayoutParams(dp(36), dp(36)))
        shellHeader.addView(text(getString(R.string.app_name), 18f, ink, true).apply {
            setPadding(dp(10), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        settingsButton = button("设置", false) {
            if (screen == Screen.SETTINGS) showScreen(settingsReturnScreen)
            else { settingsReturnScreen = screen; showScreen(Screen.SETTINGS) }
        }
        shellHeader.addView(settingsButton, LinearLayout.LayoutParams(dp(64), dp(38)))

        pageHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(16), dp(6))
            setBackgroundColor(Color.WHITE)
            visibility = View.GONE
        }
        root.addView(pageHeader)
        pageHeader.addView(text("‹", 32f, ink).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            setOnClickListener { onBackPressed() }
        }, LinearLayout.LayoutParams(dp(42), dp(44)))
        val pageLabels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        pageHeader.addView(pageLabels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        pageTitle = text("", 18f, ink, true).apply { setPadding(0, 0, 0, 0) }
        pageLabels.addView(pageTitle)
        pageSubtitle = singleLine("", 11f, muted).apply { setPadding(0, 0, 0, 0) }
        pageLabels.addView(pageSubtitle)
        pageAction = text("", 14f, teal, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), 0, dp(4), 0)
            minimumHeight = dp(44)
        }
        pageHeader.addView(pageAction)

        contentScroll = ScrollView(this).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        root.addView(contentScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        contentScroll.viewTreeObserver.addOnGlobalLayoutListener {
            val height = contentScroll.height
            if (lastContentHeight > 0 && height < lastContentHeight - dp(120) &&
                screen == Screen.MODULE && conversationModule != null) {
                contentScroll.post { contentScroll.fullScroll(View.FOCUS_DOWN) }
            }
            lastContentHeight = height
        }
        composerHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
            setBackgroundColor(Color.WHITE)
            visibility = View.GONE
        }
        root.addView(composerHost)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(26)) }
        contentScroll.addView(column)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(body)
        buildContent()
    }

    private fun toggleService() {
        if (DemoHub.running) {
            stopService(Intent(this, GlassAssistantService::class.java))
        } else {
            if (ActivityCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                requestRuntimePermissions(); toast("请先允许麦克风权限"); return
            }
            ContextCompat.startForegroundService(this, Intent(this, GlassAssistantService::class.java))
        }
    }

    private fun buildContent() {
        audioUiHandler.removeCallbacks(audioUiTicker)
        pendingLongPress?.let(audioUiHandler::removeCallbacks)
        pendingLongPress = null
        body.removeAllViews()
        shellHeader.visibility = if (screen == Screen.HOME) View.VISIBLE else View.GONE
        pageHeader.visibility = if (screen == Screen.HOME) View.GONE else View.VISIBLE
        pageTitle.text = when (screen) {
            Screen.HOME -> ""
            Screen.MODULE -> if (DemoHub.module == DemoModule.POWER)
                settings.agent(DemoHub.activeAgentId)?.name ?: "智能体" else DemoHub.module.title
            Screen.SETTINGS -> "设置"
            Screen.CHAT_SETTINGS -> "对话设置"
        }
        pageSubtitle.visibility = if (screen == Screen.MODULE) View.VISIBLE else View.GONE
        pageAction.visibility = if (screen == Screen.MODULE &&
            DemoHub.module in listOf(DemoModule.CHAT, DemoModule.POWER))
            View.VISIBLE else View.GONE
        pageAction.text = if (DemoHub.module == DemoModule.POWER) "新会话" else "设置"
        pageAction.setOnClickListener {
            if (DemoHub.module == DemoModule.POWER) {
                DemoHub.activeAgentId?.let {
                    settings.clearAgentConversation(it)
                    DemoHub.clearAgentBubbles(it)
                }
                GlassAssistantService.instance?.interruptSpeechOutput()
                GlassAssistantService.instance?.display("新会话已开始")
                buildContent()
            } else showScreen(Screen.CHAT_SETTINGS)
        }
        composerHost.removeAllViews()
        composerHost.visibility = View.GONE
        conversationContainer = null
        conversationModule = null
        conversationViews.clear()
        conversationRaw.clear()
        conversationLabels.clear()
        conversationAvatars.clear()
        conversationImages.clear()
        conversationImagePaths.clear()
        translationViews.clear()
        translationReplayViews.clear()
        phoneMicButton = null
        glassMicButton = null
        translationPcmStatus = null
        translationPlaybackStatus = null
        assistantActionButton = null
        navigationAccessView = null
        navigationScreenStatusView = null
        meetingStartButton = null
        meetingEndButton = null
        meetingPhotoButton = null
        meetingPdfButton = null
        meetingTxtButton = null
        meetingRecordContainer = null
        meetingSummaryView = null
        renderedMeetingEntries = 0
        translationLangA = null
        translationLangB = null
        sceneFeedback = null
        chatAudioStatus = null
        chatPcmStatus = null
        pcmMeter = null
        inputRecordingOverlay = null
        inputRecordingMeter = null
        inputRecordingLabel = null
        meetingPcmMeter = null
        meetingPcmStatus = null
        powerPcmMeter = null
        powerPcmStatus = null
        when (screen) {
            Screen.HOME -> buildHome()
            Screen.SETTINGS -> buildSettings()
            Screen.MODULE -> buildModulePage()
            Screen.CHAT_SETTINGS -> buildChatSettings()
        }
        updateUi()
        if (screen == Screen.MODULE && DemoHub.module in audioModules) startAudioTicker()
    }

    private fun showScreen(target: Screen) {
        if (screen == Screen.HOME && target != Screen.HOME)
            GlassAssistantService.instance?.cancelButtonTest()
        if (screen == Screen.MODULE && target != Screen.MODULE)
            GlassAssistantService.instance?.interruptSpeechOutput()
        screen = target
        buildContent()
        if (screen == Screen.MODULE && DemoHub.module in listOf(DemoModule.TRANSLATE, DemoModule.CHAT,
                DemoModule.ASSISTANT, DemoModule.POWER)) {
            contentScroll.post { contentScroll.fullScroll(View.FOCUS_DOWN) }
        } else contentScroll.post { contentScroll.scrollTo(0, 0) }
    }

    private fun buildHome() {
        val serviceCard = card(body)
        serviceCard.setPadding(dp(15), dp(10), dp(15), dp(10))
        serviceCard.addView(text("设备", 14f, ink, true))
        status = text("助手未开启", 13f, muted)
        serviceCard.addView(status)
        val controls = row(serviceCard)
        toggle = button("开启助手", true) { toggleService() }
        controls.addView(toggle, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(8) })
        controls.addView(button("搜索眼镜", false) {
            GlassAssistantService.instance?.scan() ?: toast("请先开启助手")
        }, LinearLayout.LayoutParams(0, dp(40), 1f))
        devices = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        serviceCard.addView(devices)
        serviceCard.addView(backLink("眼镜原始文字诊断  →") {
            val field = EditText(this).apply {
                setText("OK")
                hint = "输入要在眼镜上显示的文字"
                minLines = 2
                setPadding(dp(16), dp(12), dp(16), dp(12))
            }
            AlertDialog.Builder(this).setTitle("眼镜原始文字诊断")
                .setView(field)
                .setNegativeButton("取消", null)
                .setPositiveButton("发送") { _, _ ->
                    val value = field.text.toString()
                    if (value.isNotBlank())
                        GlassAssistantService.instance?.displayRawForTest(value)
                            ?: toast("请先开启助手")
                }.show()
        }.apply { textSize = 12f; minimumHeight = dp(32); setPadding(0, dp(5), 0, 0) })
        serviceCard.addView(backLink("测试眼镜按键  →") {
            GlassAssistantService.instance?.startButtonTest() ?: toast("请先开启助手")
        }.apply { textSize = 12f; minimumHeight = dp(32); setPadding(0, dp(5), 0, 0) })
        feedback = text("", 12f, muted)
        serviceCard.addView(feedback)
        deviceSignature = ""

        body.addView(text("演示场景", 15f, ink, true).apply { setPadding(dp(2), dp(5), 0, dp(8)) })
        fun addSceneTile(index: Int, title: String, summary: String, onSelect: () -> Unit) {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(7), dp(13), dp(7))
                background = round(Color.WHITE, 15f, border)
                isClickable = true
                setOnClickListener { onSelect() }
            }
            body.addView(tile, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(65)).apply {
                bottomMargin = dp(7)
            })
            tile.addView(text("%02d".format(index + 1), 13f, teal, true).apply {
                gravity = Gravity.CENTER
                background = round(pale, 11f)
                setPadding(0, 0, 0, 0)
            }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(12) })
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            tile.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            labels.addView(text(title, 15f, ink, true).apply { setPadding(0, 0, 0, 0) })
            labels.addView(text(summary, 11f, muted).apply { setPadding(0, 0, 0, 0) })
            tile.addView(text("›", 24f, muted).apply { setPadding(0, 0, 0, 0) })
        }
        fun openScene(module: DemoModule, agentId: String? = null) {
            val service = GlassAssistantService.instance
            if (service != null) service.updateModule(module, agentId)
            else {
                DemoHub.module(module, agentId)
                if (ActivityCompat.checkSelfPermission(this@DemoActivity,
                        Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    ContextCompat.startForegroundService(this@DemoActivity,
                        Intent(this@DemoActivity, GlassAssistantService::class.java))
                } else requestRuntimePermissions()
            }
            showScreen(Screen.MODULE)
        }
        DemoModule.values().filterNot { it == DemoModule.POWER }.forEachIndexed { index, module ->
            val summary = when (module) {
                DemoModule.TRANSLATE -> "手机与眼镜双向翻译"
                DemoModule.CHAT -> "语音对话 · 本地知识库"
                DemoModule.ASSISTANT -> "语音对话 · 手机能力"
                DemoModule.MEETING -> "转写 · 摘要 · 导出"
                DemoModule.POWER -> ""
            }
            addSceneTile(index, module.title, summary) { openScene(module) }
        }
        val agents = settings.agents()
        if (agents.isNotEmpty()) body.addView(text("我的智能体", 15f, ink, true).apply {
            setPadding(dp(2), dp(8), 0, dp(8))
        })
        agents.forEachIndexed { index, agent ->
            addSceneTile(index + 4, agent.name,
                if (agent.vision) "智能体平台 · 语音与拍照问答" else "智能体平台 · 语音问答") {
                openScene(DemoModule.POWER, agent.id)
            }
        }
        body.addView(button("＋ 新建智能体", false) { showAgentDialog(null) })
    }

    private fun buildModulePage() {
        if (DemoHub.module != DemoModule.CHAT && DemoHub.module != DemoModule.ASSISTANT) {
            sceneFeedback = text("", 11f, muted).apply {
                setPadding(dp(4), dp(4), dp(4), dp(5))
                maxLines = 2
            }
            body.addView(sceneFeedback)
        }
        when (DemoHub.module) {
            DemoModule.TRANSLATE -> buildTranslate()
            DemoModule.CHAT -> buildChat()
            DemoModule.ASSISTANT -> buildAssistant()
            DemoModule.MEETING -> buildMeeting()
            DemoModule.POWER -> buildPower()
        }
    }

    private fun buildTranslate() {
        val section = card(body)
        section.addView(text("当前语音识别：中文、英语；其他语种需开通多语种语音能力", 11f, muted))
        val langs = row(section)
        val a = spinner(Languages.names, DemoHub.languageA)
        val b = spinner(Languages.names, DemoHub.languageB)
        translationLangA = a
        translationLangB = b
        langs.addView(text("A 手机", 12f, muted, true))
        langs.addView(a, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(8) })
        langs.addView(text("B 眼镜", 12f, muted, true))
        langs.addView(b, LinearLayout.LayoutParams(0, dp(44), 1f))
        val applyLanguages = {
            val from = a.selectedItem.toString()
            val to = b.selectedItem.toString()
            if (from != DemoHub.languageA || to != DemoHub.languageB)
                GlassAssistantService.instance?.updateLanguages(from, to) ?: DemoHub.languages(from, to)
        }
        val listener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                applyLanguages()
                updateTranslationControls()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        a.onItemSelectedListener = listener
        b.onItemSelectedListener = listener
        buildConversationPane(DemoModule.TRANSLATE, "A 和 B 轮流录音，原音、原文与译文会显示在这里")
        buildTranslationComposer()
    }

    private fun buildChat() {
        buildConversationPane(DemoModule.CHAT, "轻触输入框打字，长按对着眼镜说话")
        buildChatComposer()
    }

    private fun buildChatSettings() {
        val voice = card(body)
        voice.addView(text("语音", 15f, ink, true))
        voice.addView(Switch(this).apply {
            text = "眼镜播报回复"
            textSize = 14f
            setTextColor(ink)
            isChecked = settings.ttsEnabled
            setOnCheckedChangeListener { _, checked -> settings.ttsEnabled = checked }
        })
        voice.addView(text("大模型回复后，通过眼镜蓝牙播放语音", 12f, muted))
        voice.addView(button("试听眼镜播报", false) {
            GlassAssistantService.instance?.testGlassesPlayback() ?: toast("请先开启助手")
        })

        val ai = card(body)
        ai.addView(text("回答方式", 15f, ink, true))
        ai.addView(Switch(this).apply {
            text = "未命中时尝试 AIUI 技能"
            textSize = 14f
            setTextColor(ink)
            isChecked = settings.aiuiSkillsEnabled
            setOnCheckedChangeListener { _, checked -> settings.aiuiSkillsEnabled = checked }
        })
        ai.addView(text("知识库优先；技能无结果时由大模型回答", 12f, muted))
        ai.addView(text("看物品指令会用眼镜拍照，并调用设置中的视觉识别模型", 12f, muted))

        val knowledgeLink = card(body)
        knowledgeLink.addView(text("知识库", 15f, ink, true))
        knowledgeLink.addView(text("导入 Word 或 TXT，供对话检索", 12f, muted))
        knowledgeLink.addView(button(if (knowledgeExpanded) "收起资料" else "管理资料", false) {
            knowledgeExpanded = !knowledgeExpanded
            buildContent()
        })
        if (knowledgeExpanded) buildKnowledgeCard()
    }

    private fun buildConversationPane(module: DemoModule, empty: String) {
        conversationModule = module
        val pane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(pane, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
        conversationContainer = pane
        pane.addView(text(empty, 13f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(42), dp(12), dp(42))
            tag = "empty"
        })
    }

    private fun buildTranslationComposer() {
        composerHost.removeAllViews()
        composerHost.visibility = View.VISIBLE
        composerHost.addView(text("点一下开始，再点一下结束。中英互译自动判断方向", 12f, muted).apply {
            gravity = Gravity.CENTER
        })
        val audioPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(2))
        }
        composerHost.addView(audioPanel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(32)))
        pcmMeter = PcmMeterView(this)
        audioPanel.addView(pcmMeter, LinearLayout.LayoutParams(dp(104), dp(24)))
        translationPcmStatus = singleLine("等待录音", 11f, muted)
        audioPanel.addView(translationPcmStatus, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val line = row(composerHost)
        phoneMicButton = button("A · 手机录音", true) {
            val service = GlassAssistantService.instance ?: run { toast("请先开启助手"); return@button }
            if (DemoHub.phoneSpeaking) service.stopPhoneSpeech() else service.startPhoneSpeech()
        }
        line.addView(phoneMicButton, LinearLayout.LayoutParams(0, dp(60), 1f).apply { rightMargin = dp(8) })
        glassMicButton = button("B · 眼镜录音", false) {
            val service = GlassAssistantService.instance ?: run { toast("请先开启助手"); return@button }
            if (DemoHub.glassRecording) service.stopTranslationGlassesSpeech()
            else service.startTranslationGlassesSpeech()
        }
        line.addView(glassMicButton, LinearLayout.LayoutParams(0, dp(60), 1f))
        translationPlaybackStatus = singleLine("", 11f, muted)
        composerHost.addView(translationPlaybackStatus)
        updateTranslationControls()
        updateTranslationAudioPanel()
    }

    private fun updateTranslationControls() {
        if (DemoHub.module != DemoModule.TRANSLATE) return
        phoneMicButton?.apply {
            val sourceSupported = DemoHub.languageA == "中文" || DemoHub.languageA == "英语"
            text = when {
                DemoHub.phoneSpeaking -> "■ 结束手机录音"
                DemoHub.translationBusy -> "A · 等待本轮完成"
                !sourceSupported -> "A · 暂不支持${DemoHub.languageA}识别"
                else -> "🎙 A · 手机录音"
            }
            isEnabled = DemoHub.phoneSpeaking || (!DemoHub.translationBusy && sourceSupported)
        }
        glassMicButton?.apply {
            val sourceSupported = DemoHub.languageB == "中文" || DemoHub.languageB == "英语"
            text = when {
                DemoHub.glassRecording -> "■ 结束眼镜录音"
                DemoHub.glassDraining -> "B · 正在补收尾包"
                DemoHub.translationBusy -> "B · 等待本轮完成"
                !sourceSupported -> "B · 暂不支持${DemoHub.languageB}识别"
                else -> "🎙 B · 眼镜录音"
            }
            isEnabled = DemoHub.glassRecording ||
                (!DemoHub.glassDraining && !DemoHub.translationBusy && sourceSupported)
        }
        translationLangA?.isEnabled = !DemoHub.translationBusy
        translationLangB?.isEnabled = !DemoHub.translationBusy
    }

    private fun buildChatComposer() {
        composerHost.removeAllViews()
        composerHost.visibility = View.VISIBLE
        val audioPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
        }
        composerHost.addView(audioPanel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(32)).apply {
            bottomMargin = dp(2)
        })
        pcmMeter = PcmMeterView(this)
        audioPanel.addView(pcmMeter, LinearLayout.LayoutParams(dp(104), dp(24)))
        chatPcmStatus = singleLine("", 11f, muted)
        audioPanel.addView(chatPcmStatus, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        chatAudioStatus = singleLine("", 11f, teal, true).apply {
            setPadding(dp(6), dp(3), 0, dp(3))
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
        }
        audioPanel.addView(chatAudioStatus)
        val line = row(composerHost)
        val edit = composerInput("轻触输入文字 · 按住眼镜说话")
        val inputFrame = FrameLayout(this)
        inputFrame.addView(edit, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        inputRecordingOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            background = round(pale, 16f, teal)
            visibility = View.GONE
            isClickable = false
        }
        inputRecordingMeter = PcmMeterView(this)
        inputRecordingOverlay?.addView(inputRecordingMeter,
            LinearLayout.LayoutParams(dp(76), dp(30)))
        inputRecordingLabel = singleLine("眼镜录音中 · 松开发送", 13f, teal, true)
        inputRecordingOverlay?.addView(inputRecordingLabel,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        inputFrame.addView(inputRecordingOverlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        installChatInputGesture(edit)
        line.addView(inputFrame, LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(8) })
        val visionAgent = if (DemoHub.module == DemoModule.POWER) settings.agent(DemoHub.activeAgentId) else null
        if (visionAgent?.vision == true) {
            line.addView(button("拍照", false) {
                GlassAssistantService.instance?.sendAgentPhoto() ?: toast("请先开启助手")
            }, LinearLayout.LayoutParams(dp(60), dp(48)).apply { rightMargin = dp(8) })
        }
        line.addView(button("发送", true) {
            val value = edit.text.toString().trim()
            if (value.isBlank()) { toast("请输入问题"); return@button }
            val service = GlassAssistantService.instance ?: run { toast("请先开启助手"); return@button }
            service.sendText(value)
            edit.text.clear()
        }, LinearLayout.LayoutParams(dp(64), dp(48)))
    }

    private fun installChatInputGesture(edit: EditText) {
        val normalHint = "轻触输入文字 · 按住眼镜说话"
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var longPressTriggered = false
        edit.isLongClickable = false
        edit.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    GlassAssistantService.instance?.interruptSpeechOutput()
                    edit.background = round(pale, 16f, teal)
                    downX = event.x
                    downY = event.y
                    longPressTriggered = false
                    val task = Runnable {
                        longPressTriggered = true
                        pushToTalkPressed = GlassAssistantService.instance?.startGlassesSpeech() == true
                        if (pushToTalkPressed) {
                            edit.hint = "正在眼镜录音，松开提交…"
                            inputRecordingOverlay?.visibility = View.VISIBLE
                            inputRecordingMeter?.render(0f, false, true)
                        } else edit.background = round(bg, 16f, border)
                    }
                    pendingLongPress = task
                    audioUiHandler.postDelayed(task, ViewConfiguration.getLongPressTimeout().toLong())
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!longPressTriggered && (kotlin.math.abs(event.x - downX) > touchSlop ||
                            kotlin.math.abs(event.y - downY) > touchSlop)) {
                        pendingLongPress?.let(audioUiHandler::removeCallbacks)
                        pendingLongPress = null
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    pendingLongPress?.let(audioUiHandler::removeCallbacks)
                    pendingLongPress = null
                    if (pushToTalkPressed) GlassAssistantService.instance?.stopGlassesSpeech()
                    pushToTalkPressed = false
                    inputRecordingOverlay?.visibility = View.GONE
                    inputRecordingMeter?.render(0f, false)
                    edit.background = round(bg, 16f, border)
                    edit.hint = normalHint
                    if (!longPressTriggered && event.actionMasked == MotionEvent.ACTION_UP) {
                        edit.requestFocus()
                        edit.setSelection(edit.text.length)
                        edit.post {
                            (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                                .showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
                        }
                    }
                    true
                }
                else -> true
            }
        }
    }

    private fun composerInput(hint: String): EditText = EditText(this).apply {
        this.hint = hint; textSize = 14f; setTextColor(ink); setHintTextColor(muted)
        setSingleLine(true)
        background = round(bg, 16f, border)
        setPadding(dp(14), 0, dp(14), 0)
    }

    private fun renderConversation() {
        val module = conversationModule ?: return
        val pane = conversationContainer ?: return
        val bubbles = DemoHub.bubbles(module)
        if (bubbles.isNotEmpty() && pane.childCount > 0 && pane.getChildAt(0).tag == "empty") pane.removeViewAt(0)
        if (module == DemoModule.TRANSLATE) {
            renderTranslationConversation(pane, bubbles)
            return
        }
        var added = false
        bubbles.forEach { bubble ->
            val existing = conversationViews[bubble.id]
            if (existing != null) {
                if (conversationRaw[bubble.id] != bubble.text) {
                    existing.text = bubbleText(bubble)
                    conversationRaw[bubble.id] = bubble.text
                }
                conversationLabels[bubble.id]?.text = bubble.label
                conversationAvatars[bubble.id]?.text = bubble.avatar
                showConversationImage(bubble)
            }
            else {
                added = true
                val messageRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = if (bubble.own) Gravity.END or Gravity.TOP else Gravity.START or Gravity.TOP
                    setPadding(dp(2), dp(3), dp(2), dp(12))
                }
                pane.addView(messageRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT))
                val avatar = text(bubble.avatar, 12f, if (bubble.own) Color.WHITE else teal, true).apply {
                    gravity = Gravity.CENTER
                    background = round(if (bubble.own) teal else pale, 15f)
                    setPadding(0, 0, 0, 0)
                }
                val stack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                val label = text(bubble.label, 11f, muted).apply {
                    gravity = if (bubble.own) Gravity.END else Gravity.START
                }
                stack.addView(label)
                val bubbleBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = round(if (bubble.own) teal else Color.WHITE, 16f,
                        if (bubble.own) null else border)
                    clipToOutline = true
                }
                val photo = ImageView(this).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    visibility = View.GONE
                    background = round(pale, 11f)
                    clipToOutline = true
                }
                bubbleBox.addView(photo, LinearLayout.LayoutParams(dp(220), dp(165)).apply {
                    setMargins(dp(6), dp(6), dp(6), 0)
                })
                val message = text("", 15f, if (bubble.own) Color.WHITE else ink).apply {
                    this.text = bubbleText(bubble)
                    setPadding(dp(13), dp(9), dp(13), dp(9))
                    maxWidth = dp(260)
                    if (bubble.audioPath != null) setOnClickListener { playVoiceClip(bubble.audioPath) }
                    else if (!bubble.own) movementMethod = LinkMovementMethod.getInstance()
                }
                bubbleBox.addView(message)
                stack.addView(bubbleBox)
                if (bubble.own) {
                    messageRow.addView(stack)
                    messageRow.addView(avatar, LinearLayout.LayoutParams(dp(30), dp(30)).apply { leftMargin = dp(8) })
                } else {
                    messageRow.addView(avatar, LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(8) })
                    messageRow.addView(stack)
                }
                conversationViews[bubble.id] = message
                conversationRaw[bubble.id] = bubble.text
                conversationLabels[bubble.id] = label
                conversationAvatars[bubble.id] = avatar
                conversationImages[bubble.id] = photo
                showConversationImage(bubble)
            }
        }
        if (added) contentScroll.post { contentScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun showConversationImage(bubble: ConversationBubble) {
        val image = conversationImages[bubble.id] ?: return
        val path = bubble.imagePath ?: return
        if (conversationImagePaths[bubble.id] == path) return
        val bitmap = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 2 })
        if (bitmap != null) {
            image.setImageBitmap(bitmap)
            image.visibility = View.VISIBLE
            conversationImagePaths[bubble.id] = path
        }
    }

    private fun renderTranslationConversation(pane: LinearLayout, bubbles: List<ConversationBubble>) {
        var added = false
        bubbles.forEach { bubble ->
            val sourceView = conversationViews[bubble.id]
            if (sourceView != null) {
                if (sourceView.text.toString() != bubble.text) sourceView.text = bubble.text
                val translation = bubble.translationText.orEmpty()
                translationViews[bubble.id]?.apply {
                    if (text.toString() != translation) text = translation
                }
                translationReplayViews[bubble.id]?.visibility =
                    if (!bubble.translationPlayable || bubble.pending || translation.isBlank()) View.GONE else View.VISIBLE
                return@forEach
            }
            added = true
            val foreground = if (bubble.own) Color.WHITE else ink
            val caption = if (bubble.own) pale else muted
            val messageRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = if (bubble.own) Gravity.END or Gravity.TOP else Gravity.START or Gravity.TOP
                setPadding(dp(2), dp(2), dp(2), dp(7))
            }
            pane.addView(messageRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT))
            val avatar = text(bubble.avatar, 11f, if (bubble.own) Color.WHITE else teal, true).apply {
                gravity = Gravity.CENTER
                background = round(if (bubble.own) teal else pale, 15f)
                setPadding(0, 0, 0, 0)
            }
            val availableWidth = (if (pane.width > 0) pane.width else
                resources.displayMetrics.widthPixels - dp(32)).coerceAtLeast(dp(180))
            val cardWidth = minOf(dp(190), (availableWidth - dp(44)).coerceAtLeast(dp(136)))
            val stack = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            stack.addView(text(bubble.label, 10f, muted).apply {
                gravity = if (bubble.own) Gravity.END else Gravity.START
            })
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(9), dp(6), dp(9), dp(6))
                background = round(if (bubble.own) teal else Color.WHITE, 13f,
                    if (bubble.own) null else border)
            }
            stack.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val duration = "%.1f".format(bubble.audioDurationMs / 1000.0)
            card.addView(text("▶ 原音  $duration 秒", 12f, foreground, true).apply {
                isClickable = true
                contentDescription = "播放${bubble.label}的原始录音"
                setOnClickListener { bubble.audioPath?.let { playVoiceClip(it, bubble.own) } }
            })
            card.addView(text("原文 · ${bubble.sourceLanguage}", 10f, caption))
            val source = text(bubble.text, 13f, foreground).apply {
                setHorizontallyScrolling(false)
                breakStrategy = android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY
            }
            card.addView(source, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            card.addView(View(this).apply { setBackgroundColor(if (bubble.own) pale else border) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    topMargin = dp(5); bottomMargin = dp(5)
                })
            card.addView(text("译文 · ${bubble.targetLanguage}", 10f, caption))
            val translation = text(bubble.translationText.orEmpty(), 13f, foreground, true).apply {
                setHorizontallyScrolling(false)
                breakStrategy = android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY
            }
            card.addView(translation, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            val replay = text(if (bubble.own) "▶ 眼镜播报译文" else "▶ 手机播报译文",
                11f, if (bubble.own) pale else teal, true).apply {
                isClickable = true
                visibility = if (!bubble.translationPlayable || bubble.pending ||
                    bubble.translationText.isNullOrBlank()) View.GONE else View.VISIBLE
                setOnClickListener {
                    GlassAssistantService.instance?.replayTranslation(bubble.id)
                        ?: toast("请先开启助手")
                }
            }
            card.addView(replay)
            if (bubble.own) {
                messageRow.addView(stack, LinearLayout.LayoutParams(cardWidth,
                    ViewGroup.LayoutParams.WRAP_CONTENT))
                messageRow.addView(avatar, LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                    leftMargin = dp(6)
                })
            } else {
                messageRow.addView(avatar, LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                    rightMargin = dp(6)
                })
                messageRow.addView(stack, LinearLayout.LayoutParams(cardWidth,
                    ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            conversationViews[bubble.id] = source
            translationViews[bubble.id] = translation
            translationReplayViews[bubble.id] = replay
        }
        if (added) contentScroll.post { contentScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun bubbleText(bubble: ConversationBubble): CharSequence =
        if (bubble.own) bubble.text else MarkdownRenderer.render(bubble.text, teal, muted, pale)

    private fun buildAssistant() {
        navigationAccessView = text("", 11f, teal).apply {
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = round(pale, 10f)
            setOnClickListener {
                if (NavigationSync.isActive(this@DemoActivity)) {
                    NavigationSync.stop(this@DemoActivity)
                    toast("导航提示同步已停止")
                    updateNavigationAccessView()
                } else if (NavigationSync.hasNotificationAccess(this@DemoActivity) ||
                    NavigationAccessibilityBridge.isEnabled(this@DemoActivity)) {
                    NavigationSync.begin(this@DemoActivity, "")
                    updateNavigationAccessView()
                } else {
                    try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    catch (e: Exception) { toast("无法打开通知读取设置：${e.message}") }
                }
            }
        }
        body.addView(navigationAccessView)
        navigationScreenStatusView = text("", 11f, muted).apply {
            setPadding(dp(10), dp(5), dp(10), dp(7))
            setOnClickListener { NavigationAccessibilityBridge.openSettings(this@DemoActivity) }
        }
        body.addView(navigationScreenStatusView)
        updateNavigationAccessView()
        buildConversationPane(DemoModule.ASSISTANT, "告诉助手你想做什么，例如导航、打电话或设置闹钟")
        buildChatComposer()
        assistantActionButton = button("执行手机操作", false) {
            val action = DemoHub.pendingAction ?: run { toast("请先识别指令"); return@button }
            if (action.kind == "call") {
                if (PhoneIntentParser.callNumber(action.value) == null) {
                    reportAssistantActionFeedback("没有识别到有效电话号码，请说出号码后重试")
                    return@button
                }
                if (ActivityCompat.checkSelfPermission(this, Manifest.permission.CALL_PHONE) !=
                    PackageManager.PERMISSION_GRANTED) {
                    pendingCallPermissionAction = action
                    ActivityCompat.requestPermissions(this,
                        arrayOf(Manifest.permission.CALL_PHONE), 71)
                    return@button
                }
            }
            executeAssistantAction(action)
        }
        composerHost.addView(assistantActionButton)
    }

    private fun executeAssistantAction(action: AssistantAction) {
        try {
            val feedback = PhoneIntentParser.execute(this, action)
            DemoHub.action(null)
            reportAssistantActionFeedback(feedback)
            if (action.kind == "navigation")
                GlassAssistantService.instance?.navigationStarted(action.value)
            updateNavigationAccessView()
        } catch (e: Exception) {
            reportAssistantActionFeedback("操作未完成：${e.message}")
        }
    }

    private fun reportAssistantActionFeedback(feedback: String) {
        GlassAssistantService.instance?.reportActionResult(feedback)
            ?: DemoHub.addBubble(DemoModule.ASSISTANT, false, "AI", "手机反馈", feedback)
    }

    private fun updateNavigationAccessView() {
        navigationAccessView?.apply {
            val access = NavigationSync.hasNotificationAccess(this@DemoActivity)
            val active = NavigationSync.isActive(this@DemoActivity)
            text = when {
                !access && !NavigationAccessibilityBridge.isEnabled(this@DemoActivity) ->
                    "导航提示同步 · 点此授权读取地图通知"
                active -> "导航提示同步已开启 · 点此停止"
                else -> "导航提示同步已就绪 · 点此开启"
            }
        }
        navigationScreenStatusView?.apply {
            text = if (NavigationAccessibilityBridge.isEnabled(this@DemoActivity))
                "百度地图画面读取已授权 · 导航时同步距离和路名"
            else "百度地图画面读取 · 点此开启无障碍服务（无需 AK）"
        }
    }

    private fun buildMeeting() {
        val controls = card(body)
        controls.addView(text("眼镜实时转写 · 会议材料拍照 · 结束后生成纪要", 12f, muted))
        val audioPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, dp(3))
        }
        controls.addView(audioPanel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(36)))
        meetingPcmMeter = PcmMeterView(this)
        audioPanel.addView(meetingPcmMeter, LinearLayout.LayoutParams(dp(86), dp(26)))
        meetingPcmStatus = singleLine("等待开始会议", 12f, muted)
        audioPanel.addView(meetingPcmStatus, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val actions = row(controls)
        meetingStartButton = button("开始会议", true) {
            val service = GlassAssistantService.instance ?: run { toast("请先开启助手"); return@button }
            service.startMeeting()
        }
        actions.addView(meetingStartButton, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
            rightMargin = dp(8)
        })
        meetingEndButton = button("结束会议", false) {
            GlassAssistantService.instance?.stopMeeting() ?: toast("请先开启助手")
        }
        actions.addView(meetingEndButton, LinearLayout.LayoutParams(0, dp(46), 1f))
        meetingPhotoButton = button("拍摄会议材料 · 眼镜", false) {
            GlassAssistantService.instance?.takeMeetingPhoto() ?: toast("请先开启助手")
        }
        controls.addView(meetingPhotoButton)
        val exports = row(controls)
        meetingPdfButton = button("导出纪要 PDF", false) {
            if (DemoHub.meetingEntries.isEmpty()) { toast("尚无会议记录"); return@button }
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "application/pdf"
                putExtra(Intent.EXTRA_TITLE, "AI眼镜会议纪要.pdf")
            }, 83)
        }
        exports.addView(meetingPdfButton, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
            rightMargin = dp(8)
        })
        meetingTxtButton = button("导出文本", false) {
            exportText = "会议纪要\n\n${DemoHub.meetingSummary}\n\n会议详细记录\n\n" +
                DemoHub.meetingEntries.joinToString("\n") {
                    "[${it.time}] ${if (it.photoPath == null) it.text else "会议材料照片：${it.photoPath.substringAfterLast('/')}"}"
                }
            if (DemoHub.meetingEntries.isEmpty()) { toast("尚无会议记录"); return@button }
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "text/plain"
                putExtra(Intent.EXTRA_TITLE, "AI眼镜会议纪要.txt")
            }, 82)
        }
        exports.addView(meetingTxtButton, LinearLayout.LayoutParams(0, dp(44), 1f))
        val summary = card(body)
        summary.addView(text("会议纪要", 15f, ink, true))
        meetingSummaryView = text("结束会议后生成摘要与待办", 14f, ink)
        summary.addView(meetingSummaryView)
        val details = card(body)
        details.addView(text("会议详细记录", 15f, ink, true))
        meetingRecordContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        details.addView(meetingRecordContainer)
        meetingLiveView = text("", 14f, teal).apply { visibility = View.GONE }
        details.addView(meetingLiveView)
        updateMeetingUi()
        updateMeetingAudioPanel()
    }

    private fun updateMeetingUi() {
        meetingStartButton?.isEnabled = !DemoHub.meetingRecording &&
            DemoHub.meetingSummary != "正在生成会议纪要…"
        meetingEndButton?.isEnabled = DemoHub.meetingRecording
        meetingPhotoButton?.isEnabled = DemoHub.meetingRecording
        val canExport = !DemoHub.meetingRecording && DemoHub.meetingEntries.isNotEmpty() &&
            DemoHub.meetingSummary != "正在生成会议纪要…"
        meetingPdfButton?.isEnabled = canExport
        meetingTxtButton?.isEnabled = canExport
        meetingSummaryView?.text = MarkdownRenderer.render(
            DemoHub.meetingSummary.ifBlank { if (DemoHub.meetingRecording) "会议进行中，结束后生成纪要" else "结束会议后生成摘要与待办" },
            teal, muted, pale)
        updateMeetingAudioPanel()
        val container = meetingRecordContainer ?: return
        meetingLiveView?.apply {
            val live = DemoHub.meetingLiveLine
            visibility = if (DemoHub.meetingRecording && live.isNotBlank()) View.VISIBLE else View.GONE
            text = if (live.isBlank()) "" else "识别中 · $live"
        }
        if (renderedMeetingEntries > DemoHub.meetingEntries.size) {
            container.removeAllViews()
            renderedMeetingEntries = 0
        }
        if (DemoHub.meetingEntries.isEmpty() && container.childCount == 0)
            container.addView(text("等待眼镜录音转写…", 13f, muted).apply { tag = "empty" })
        if (DemoHub.meetingEntries.isNotEmpty() && container.childCount > 0 &&
            container.getChildAt(0).tag == "empty") container.removeViewAt(0)
        val entries = DemoHub.meetingEntries
        while (renderedMeetingEntries < entries.size) {
            val entry = entries[renderedMeetingEntries++]
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = round(bg, 12f)
            }
            container.addView(item, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
            item.addView(text(entry.time, 11f, teal, true))
            item.addView(text(entry.text, 14f, ink))
            entry.photoPath?.let { path ->
                val bitmap = BitmapFactory.decodeFile(path)
                if (bitmap != null) item.addView(ImageView(this).apply {
                    setImageBitmap(bitmap)
                    adjustViewBounds = true
                    maxHeight = dp(220)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                })
            }
            contentScroll.post { contentScroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    private fun buildPower() {
        buildConversationPane(DemoModule.POWER, "轻触输入框打字，长按对着眼镜说话")
        buildChatComposer()
    }

    private fun submitText(edit: EditText) {
        val value = edit.text.toString().trim()
        if (value.isEmpty()) { toast("请输入内容"); return }
        GlassAssistantService.instance?.sendText(value) ?: toast("请先开启助手")
    }

    private fun addResults(title: String) {
        val panel = card(body)
        panel.addView(text(title, 17f, ink, true))
        inputResult = text("等待输入…", 13f, muted)
        outputResult = text("结果将在这里显示", 16f, ink).apply {
            movementMethod = LinkMovementMethod.getInstance()
        }
        detailResult = text("", 12f, muted)
        panel.addView(inputResult)
        panel.addView(outputResult)
        panel.addView(detailResult)
    }

    private fun buildKnowledgeCard() {
        val panel = card(body)
        panel.addView(text("轻量知识库", 17f, ink, true))
        panel.addView(text("支持 Word .docx 和 TXT，本机保存提取的文字。", 12f, muted))
        panel.addView(button("导入资料", false) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/plain", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
            }, 81)
        })
        val items = knowledge.items()
        if (items.isEmpty()) panel.addView(text("还没有导入资料", 13f, muted))
        items.forEach { item ->
            val line = row(panel)
            line.addView(text(item.name, 13f, ink), LinearLayout.LayoutParams(0, dp(42), 1f))
            line.addView(button("删除", false) {
                AlertDialog.Builder(this).setMessage("删除 ${item.name}？")
                    .setPositiveButton("删除") { _, _ -> knowledge.remove(item.name); buildContent() }
                    .setNegativeButton("取消", null).show()
            })
        }
    }

    private fun buildSettings() {
        val providerCard = card(body)
        val providerHeader = row(providerCard)
        providerHeader.addView(text("模型渠道", 17f, ink, true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        providerHeader.addView(button("添加", false) { showProviderDialog(null) },
            LinearLayout.LayoutParams(dp(88), dp(48)))
        if (settings.providers().isEmpty()) providerCard.addView(text("添加 OpenAI 兼容接口或本地模型地址", 12f, muted))
        settings.providers().forEach { provider ->
            addDivider(providerCard)
            val item = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(7), 0, 0) }
            providerCard.addView(item)
            item.addView(singleLine(provider.name, 15f, ink, true))
            item.addView(singleLine(provider.modelNames().joinToString("、"), 12f, muted))
            item.addView(singleLine(provider.baseUrl, 12f, muted))
            val actions = row(item)
            actions.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            actions.addView(button("编辑", false) { showProviderDialog(provider) },
                LinearLayout.LayoutParams(dp(78), dp(48)).apply { rightMargin = dp(8) })
            actions.addView(button("删除", false) {
                AlertDialog.Builder(this).setMessage("删除渠道商 ${provider.name}？")
                    .setPositiveButton("删除") { _, _ -> settings.removeProvider(provider.id); buildContent() }
                    .setNegativeButton("取消", null).show()
            }, LinearLayout.LayoutParams(dp(78), dp(48)))
        }

        val selection = card(body)
        selection.addView(text("模型选择", 17f, ink, true))
        if (settings.providers().isEmpty()) selection.addView(text("添加渠道后即可选择默认模型", 12f, muted))
        else {
            val default = settings.defaultModel()
            settingRow(selection, "默认模型", default?.let(::modelLabel) ?: "尚未选择",
                test = { testDefaultModel() }) {
                showModelPicker(null)
            }
            DemoModule.values().forEach { module ->
                val override = settings.moduleModel(module)
                val summary = override?.let(::modelLabel) ?: "跟随默认模型"
                settingRow(selection, module.title, summary) { showModelPicker(module) }
            }
            settingRow(selection, "视觉识别模型", settings.visionModel()?.let(::modelLabel)
                ?: "尚未选择 · 需支持图片输入") { showVisionModelPicker() }
        }

        val speechCard = card(body)
        speechCard.addView(text("语音服务", 17f, ink, true))
        settingRow(speechCard, "讯飞 AIUI", if (settings.aiuiAppId.isBlank()) "尚未配置" else "AppID 已配置") {
            showAiuiDialog()
        }

        val agentCard = card(body)
        agentCard.addView(text("智能体平台", 17f, ink, true))
        settings.agents().forEach { agent ->
            settingRow(agentCard, agent.name,
                if (agent.vision) "${agent.baseUrl} · 已开启眼镜拍照" else agent.baseUrl) {
                showAgentActions(agent)
            }
        }
        agentCard.addView(button("＋ 新建智能体", false) { showAgentDialog(null) })

        val displayCard = card(body)
        displayCard.addView(text("眼镜显示", 17f, ink, true))
        settingRow(displayCard, "文字页面包名", settings.textDisplayPackage) { showDisplayPackageDialog() }
    }

    private fun modelLabel(choice: Pair<DemoSettings.Provider, String>): String =
        "${choice.second} · ${choice.first.name}"

    private fun testDefaultModel() {
        val (provider, model) = settings.defaultModel() ?: run {
            toast("请先选择默认模型")
            return
        }
        if (modelTestRunning) return
        modelTestRunning = true
        val resultDialog = AlertDialog.Builder(this)
            .setTitle("测试默认模型")
            .setMessage("正在连接 $model…")
            .setNegativeButton("关闭", null)
            .show()
        Thread {
            val result = runCatching { ModelClient().testConnection(provider, model) }
            runOnUiThread {
                modelTestRunning = false
                if (isDestroyed || !resultDialog.isShowing) return@runOnUiThread
                resultDialog.setMessage(result.fold(
                    onSuccess = { "连接成功\n模型：$model\n回复：${it.take(160)}" },
                    onFailure = { "测试失败：${it.message ?: it.javaClass.simpleName}" }
                ))
            }
        }.start()
    }

    private fun showModelPicker(module: DemoModule?) {
        val models = settings.providers().flatMap { provider -> provider.modelNames().map { provider to it } }
        if (models.isEmpty()) { toast("请先添加模型渠道"); return }
        val labels = models.map { "${it.first.name}\n${it.second}" }
        val current = if (module == null) settings.defaultModel() else settings.moduleModel(module)
        val selected = models.indexOfFirst { it.first.id == current?.first?.id && it.second == current?.second }
        val choices = if (module == null) labels else listOf("使用默认模型") + labels
        AlertDialog.Builder(this)
            .setTitle(if (module == null) "选择默认模型" else "${module.title}使用的模型")
            .setSingleChoiceItems(choices.toTypedArray(), if (module == null) selected else selected + 1) { dialog, index ->
                if (module != null && index == 0) settings.clearModelOverride(module)
                else {
                    val (provider, model) = models[if (module == null) index else index - 1]
                    if (module == null) settings.selectDefaultModel(provider, model)
                    else settings.selectModel(module, provider, model)
                }
                dialog.dismiss()
                buildContent()
            }
            .setNegativeButton("取消", null).show()
    }

    private fun showVisionModelPicker() {
        val models = settings.providers().flatMap { provider ->
            provider.modelNames().map { provider to it }
        }
        if (models.isEmpty()) { toast("请先添加视觉模型渠道"); return }
        val current = settings.visionModel()
        val selected = models.indexOfFirst {
            it.first.id == current?.first?.id && it.second == current?.second
        }
        AlertDialog.Builder(this).setTitle("选择支持图片输入的视觉模型")
            .setSingleChoiceItems(models.map { "${it.first.name}\n${it.second}" }.toTypedArray(),
                selected) { dialog, index ->
                val (provider, model) = models[index]
                settings.selectVisionModel(provider, model)
                dialog.dismiss()
                buildContent()
            }.setNegativeButton("取消", null).show()
    }

    private fun showDisplayPackageDialog() {
        val form = dialogForm()
        val field = labeledInput(form, "眼镜端 RPK 包名", "com.ifly.g19.textdisplay").apply {
            setText(settings.textDisplayPackage); setSingleLine(true)
        }
        AlertDialog.Builder(this).setTitle("眼镜文字显示").setView(form)
            .setPositiveButton("保存") { _, _ ->
                settings.textDisplayPackage = field.text.toString()
                buildContent()
            }.setNegativeButton("取消", null).show()
    }

    private fun showAiuiDialog() {
        val form = dialogForm()
        val id = labeledInput(form, "AppID", "输入讯飞 AppID").apply { setText(settings.aiuiAppId); setSingleLine(true) }
        val key = labeledInput(form, "Key", "输入讯飞 Key").apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            setText(settings.aiuiKey)
        }
        val secret = labeledInput(form, "API Secret", "若有则填写").apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            setText(settings.aiuiSecret)
        }
        AlertDialog.Builder(this).setTitle("讯飞 AIUI 配置").setView(form)
            .setPositiveButton("保存") { _, _ ->
                settings.aiuiAppId = id.text.toString(); settings.aiuiKey = key.text.toString()
                settings.aiuiSecret = secret.text.toString()
                GlassAssistantService.instance?.reloadSpeech()
                buildContent()
            }.setNegativeButton("取消", null).show()
    }

    private fun showAgentActions(agent: DemoSettings.AgentProfile) {
        AlertDialog.Builder(this).setTitle(agent.name)
            .setItems(arrayOf("编辑配置", "删除智能体")) { _, choice ->
                if (choice == 0) showAgentDialog(agent)
                else AlertDialog.Builder(this).setTitle("删除${agent.name}？")
                    .setMessage("此智能体的配置和会话记录会从本机移除。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("删除") { _, _ ->
                        settings.removeAgent(agent.id)
                        buildContent()
                    }.show()
            }.show()
    }

    private fun showAgentDialog(current: DemoSettings.AgentProfile?) {
        val form = dialogForm()
        val name = labeledInput(form, "智能体名称", "例如：电力智能体").apply {
            setText(current?.name.orEmpty())
            setSingleLine(true)
        }
        val url = labeledInput(form, "平台 API 地址", TeacherDefaults.DIFY_URL).apply {
            setText(current?.baseUrl ?: TeacherDefaults.DIFY_URL)
            setSingleLine(true)
        }
        val key = labeledInput(form, "应用 API Key", "app-...").apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            setText(current?.apiKey.orEmpty())
        }
        val photo = CheckBox(this).apply {
            text = "需要眼镜拍照（说“看一下/拍一下/识别”时先让眼镜拍照再提问）"
            textSize = 13f
            isChecked = current?.vision == true
            setPadding(0, dp(8), 0, dp(4))
        }
        form.addView(photo)
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (current == null) "新建智能体" else "编辑智能体")
            .setView(form)
            .setPositiveButton("保存", null)
            .setNeutralButton("测试连接", null)
            .setNegativeButton("取消", null).show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val base = url.text.toString().trim()
            val token = key.text.toString().trim()
            val title = name.text.toString().trim()
            if (title.isBlank() || base.isBlank() || token.isBlank()) {
                toast("名称、API 地址和 Key 均需填写")
                return@setOnClickListener
            }
            if (!base.startsWith("http://") && !base.startsWith("https://")) {
                toast("API 地址需以 http:// 或 https:// 开头")
                return@setOnClickListener
            }
            val profile = if (current == null) settings.newAgent(title, base, token, photo.isChecked)
                else current.copy(name = title, baseUrl = base.trimEnd('/'), apiKey = token,
                    vision = photo.isChecked)
            settings.saveAgent(profile)
            dialog.dismiss()
            buildContent()
        }
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val base = url.text.toString().trim()
            val token = key.text.toString().trim()
            if (base.isBlank() || token.isBlank()) {
                toast("请先填写 API 地址和 Key")
                return@setOnClickListener
            }
            Thread {
                val result = runCatching { DifyAgentClient().info(base, token) }
                runOnUiThread {
                    val message = result.fold(
                        onSuccess = { "连接成功：${it.name} (${it.mode})" },
                        onFailure = { "连接失败：${it.message}" })
                    toast(message)
                }
            }.start()
        }
    }

    private fun showProviderDialog(current: DemoSettings.Provider?) {
        val form = dialogForm()
        val name = labeledInput(form, "渠道名称", "例如 oMLX Local").apply {
            setText(current?.name.orEmpty()); setSingleLine(true)
        }
        val url = labeledInput(form, "API 地址", "http://电脑IP:端口/v1").apply {
            setText(current?.baseUrl.orEmpty()); setSingleLine(true)
        }
        val key = labeledInput(form, "API Key", "本地服务可留空").apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            transformationMethod = PasswordTransformationMethod.getInstance()
            setText(current?.apiKey.orEmpty())
        }
        val models = labeledInput(form, "模型名称", "多个模型用逗号分隔").apply {
            setText(current?.models.orEmpty()); setSingleLine(true)
        }
        AlertDialog.Builder(this).setTitle(if (current == null) "添加模型渠道商" else "编辑模型渠道商")
            .setView(form).setPositiveButton("保存") { _, _ ->
                if (name.text.isBlank() || url.text.isBlank() || models.text.isBlank()) { toast("名称、URL、模型必填"); return@setPositiveButton }
                val p = current?.copy(name = name.text.toString(), baseUrl = url.text.toString(),
                    apiKey = key.text.toString(), models = models.text.toString())
                    ?: settings.newProvider(name.text.toString(), url.text.toString(), key.text.toString(), models.text.toString())
                settings.saveProvider(p)
                if (settings.defaultModel() == null) settings.selectDefaultModel(p, p.modelNames().first())
                buildContent()
            }.setNegativeButton("取消", null).show()
    }

    private fun dialogForm() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0)
    }

    private fun labeledInput(form: LinearLayout, label: String, hint: String): EditText {
        form.addView(text(label, 12f, muted, true))
        return input(hint, 1).also { form.addView(it) }
    }

    private fun singleLine(value: String, size: Float, color: Int, bold: Boolean = false): TextView =
        text(value, size, color, bold).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            contentDescription = value
        }

    private fun addDivider(parent: LinearLayout) {
        parent.addView(View(this).apply { setBackgroundColor(border) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = dp(8) })
    }

    private fun settingRow(parent: LinearLayout, title: String, summary: String,
                           test: (() -> Unit)? = null, click: () -> Unit) {
        addDivider(parent)
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            isClickable = true
            isFocusable = true
            contentDescription = "$title，$summary"
            setOnClickListener { click() }
        }
        parent.addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT))
        val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        line.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        labels.addView(singleLine(title, 14f, ink, true))
        labels.addView(singleLine(summary, 12f, muted))
        if (test != null) line.addView(button("测试", false, test),
            LinearLayout.LayoutParams(dp(68), dp(42)).apply { rightMargin = dp(8) })
        line.addView(text("›", 23f, teal), LinearLayout.LayoutParams(dp(22), ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun updateUi() {
        if (::settingsButton.isInitialized) settingsButton.text = if (screen == Screen.SETTINGS) "完成" else "设置"
        if (screen == Screen.MODULE) {
            pageSubtitle.text = if (DemoHub.connection.startsWith("眼镜已连接"))
                "眼镜已连接" else DemoHub.connection
        }
        if (screen == Screen.MODULE) sceneFeedback?.apply {
            text = DemoHub.detail
            visibility = if (DemoHub.detail.isBlank()) View.GONE else View.VISIBLE
        }
        if (screen == Screen.MODULE && DemoHub.module in listOf(DemoModule.CHAT,
                DemoModule.ASSISTANT, DemoModule.POWER)) {
            updateAudioPanel()
        }
        if (screen == Screen.HOME && ::status.isInitialized) {
            status.text = DemoHub.connection
            feedback.text = DemoHub.detail
            feedback.visibility = if (DemoHub.detail.isBlank()) View.GONE else View.VISIBLE
            toggle.text = if (DemoHub.running) "关闭助手" else "开启助手"
            if (DemoHub.devices.joinToString { it.first + it.second } != deviceSignature || devices.childCount == 0) {
                deviceSignature = DemoHub.devices.joinToString { it.first + it.second }
                devices.removeAllViews()
                DemoHub.devices.forEach { (id, name) ->
                    devices.addView(button("连接 $name", false) {
                        GlassAssistantService.instance?.connect(id) ?: toast("请先开启助手")
                    })
                }
            }
        }
        if (screen == Screen.MODULE && DemoHub.module in listOf(DemoModule.TRANSLATE, DemoModule.CHAT,
                DemoModule.ASSISTANT, DemoModule.POWER)) {
            renderConversation()
            if (DemoHub.module == DemoModule.TRANSLATE) {
                updateTranslationControls()
                updateTranslationAudioPanel()
            }
            if (DemoHub.module == DemoModule.ASSISTANT) assistantActionButton?.apply {
                visibility = if (DemoHub.pendingAction == null) View.GONE else View.VISIBLE
                text = DemoHub.pendingAction?.let { "执行 · ${it.title}" } ?: "执行手机操作"
            }
            if (DemoHub.module == DemoModule.ASSISTANT) updateNavigationAccessView()
        } else if (screen == Screen.MODULE && DemoHub.module == DemoModule.MEETING) {
            updateMeetingUi()
        } else if (::inputResult.isInitialized && screen == Screen.MODULE) {
            inputResult.text = if (DemoHub.module == DemoModule.MEETING) DemoHub.meetingText.ifBlank { "等待转写…" }
                else DemoHub.input.ifBlank { "等待输入…" }
            outputResult.text = MarkdownRenderer.render(
                if (DemoHub.module == DemoModule.MEETING) DemoHub.meetingSummary.ifBlank { "停止录音后显示会议纪要" }
                else DemoHub.output.ifBlank { "结果将在这里显示" }, teal, muted, pale)
            detailResult.text = DemoHub.detail
        }
    }

    private fun startAudioTicker() {
        audioUiHandler.removeCallbacks(audioUiTicker)
        audioUiHandler.post(audioUiTicker)
    }

    private fun updateTranslationAudioPanel() {
        val recording = DemoHub.phoneSpeaking || DemoHub.glassRecording || DemoHub.glassDraining
        val receiving = recording && DemoHub.lastPcmAt > 0 &&
            SystemClock.elapsedRealtime() - DemoHub.lastPcmAt < 1_200L
        pcmMeter?.render(DemoHub.pcmLevel, receiving, recording && !receiving)
        pulseRecordingButton(phoneMicButton, DemoHub.phoneSpeaking)
        pulseRecordingButton(glassMicButton, DemoHub.glassRecording)
        translationPcmStatus?.text = when {
            DemoHub.phoneSpeaking && receiving -> "请对着手机说话 · ${formatPcmTime()}"
            DemoHub.glassDraining -> "补收尾包 · 已收 ${formatPcmTime()} / ${DemoHub.pcmFrames} 包"
            DemoHub.glassRecording && receiving ->
                "请对着眼镜说话 · ${formatPcmTime()}"
            DemoHub.phoneSpeaking -> "正在打开手机麦克风…"
            DemoHub.glassRecording -> "正在等待眼镜 PCM…"
            DemoHub.translationBusy -> "正在识别或翻译…"
            else -> "A 手机 · ${DemoHub.languageA}　B 眼镜 · ${DemoHub.languageB}"
        }
        translationPlaybackStatus?.apply {
            val value = DemoHub.playbackStatus
            text = value
            visibility = if (value == "尚未播报" || value.isBlank()) View.GONE else View.VISIBLE
        }
    }

    private fun updateAudioPanel() {
        val connected = DemoHub.connection.startsWith("眼镜已连接")
        val recording = DemoHub.glassRecording || DemoHub.glassDraining
        val receiving = connected && recording && DemoHub.lastPcmAt > 0 &&
            SystemClock.elapsedRealtime() - DemoHub.lastPcmAt < 1_200L
        pcmMeter?.render(DemoHub.pcmLevel, receiving, recording && !receiving)
        inputRecordingMeter?.render(DemoHub.pcmLevel, receiving,
            pushToTalkPressed && !receiving)
        inputRecordingLabel?.text = when {
            receiving -> "正在录音 · ${DemoHub.pcmFrames} 包 · 松开发送"
            pushToTalkPressed && DemoHub.pcmFrames > 0L -> "等待新音频包 · 松开发送"
            else -> "眼镜录音中 · 松开发送"
        }
        chatPcmStatus?.text = when {
            !connected -> "眼镜未连接，无法语音输入"
            DemoHub.glassDraining ->
                "补收尾包 · 已收 ${formatPcmTime()} / ${DemoHub.pcmFrames} 包"
            DemoHub.glassRecording && receiving ->
                "眼镜录音中 · 已收 ${formatPcmTime()} / ${DemoHub.pcmFrames} 包"
            DemoHub.glassRecording && DemoHub.pcmFrames > 0L ->
                "等待眼镜新音频包 · 已收 ${DemoHub.pcmFrames} 包"
            DemoHub.glassRecording -> "等待眼镜发送首个音频包…"
            DemoHub.pcmFrames == 0L -> "长按输入框，通过眼镜说话"
            DemoHub.recognitionStatus.contains("断开") || DemoHub.recognitionStatus.contains("失败") ->
                DemoHub.recognitionStatus
            DemoHub.pcmFrames > 0 -> "已收 ${DemoHub.pcmFrames} 包 · 点气泡播放"
            else -> "等待眼镜语音"
        }
        chatAudioStatus?.apply {
            text = if (DemoHub.bluetoothAudioReady) "播放已连" else "播放未连 ›"
            contentDescription = if (DemoHub.bluetoothAudioReady)
                "蓝牙媒体播放已连接，点此打开蓝牙设置" else
                "眼镜 SDK 录音连接与蓝牙媒体播放连接是两条通道。播放未连接，点此打开蓝牙设置"
        }
    }

    private fun formatPcmTime(): String {
        val tenths = (DemoHub.pcmDurationMs + 50L) / 100L
        return "${tenths / 10}.${tenths % 10} 秒"
    }

    private fun updateMeetingAudioPanel() {
        val recording = DemoHub.meetingRecording
        val connected = DemoHub.connection.startsWith("眼镜已连接")
        val receiving = recording && connected && DemoHub.lastPcmAt > 0 &&
            SystemClock.elapsedRealtime() - DemoHub.lastPcmAt < 1_200L
        meetingPcmMeter?.render(DemoHub.pcmLevel, receiving, recording && !receiving)
        pulseRecordingButton(meetingEndButton, recording)
        meetingPcmStatus?.text = when {
            !recording -> "等待开始会议"
            !connected -> "眼镜已断开，等待重连"
            receiving -> "眼镜收音中 · ${DemoHub.pcmFrames} 包"
            DemoHub.pcmFrames > 0L -> "等待新音频包 · 已收 ${DemoHub.pcmFrames} 包"
            else -> "等待眼镜发送首个音频包…"
        }
    }

    private fun updatePowerAudioPanel() {
        val connected = DemoHub.connection.startsWith("眼镜已连接")
        val receiving = connected && DemoHub.lastPcmAt > 0 &&
            SystemClock.elapsedRealtime() - DemoHub.lastPcmAt < 1_200L
        powerPcmMeter?.render(DemoHub.pcmLevel, receiving, connected && !receiving)
        powerPcmStatus?.text = when {
            !connected -> "眼镜未连接，无法语音提问"
            receiving -> "眼镜收音中 · ${DemoHub.pcmFrames} 包"
            DemoHub.pcmFrames > 0L -> "等待新音频包 · 已收 ${DemoHub.pcmFrames} 包"
            else -> "正在等待眼镜语音…"
        }
    }

    private fun pulseRecordingButton(button: Button?, active: Boolean) {
        button ?: return
        if (!active) {
            button.alpha = 1f
            button.scaleX = 1f
            button.scaleY = 1f
            return
        }
        val wave = ((kotlin.math.sin(SystemClock.elapsedRealtime() / 170.0) + 1.0) / 2.0).toFloat()
        button.alpha = 0.78f + 0.22f * wave
        button.scaleX = 1f + 0.018f * wave
        button.scaleY = 1f + 0.018f * wave
    }

    private fun playVoiceClip(path: String, phoneSpeaker: Boolean? = null) {
        clipPlayer?.release(); clipPlayer = null
        var pendingPlayer: MediaPlayer? = null
        try {
            val player = MediaPlayer()
            pendingPlayer = player
            player.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            player.setDataSource(path)
            val manager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val bluetooth = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
            }.let { outputs ->
                outputs.firstOrNull { DemoHub.connection.contains(it.productName.toString(), true) }
                    ?: outputs.singleOrNull()
            }
            val target = when (phoneSpeaker) {
                true -> manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                false -> bluetooth
                null -> bluetooth
            }
            if (phoneSpeaker != null && target == null) error("目标播放设备未连接")
            val preferred = target != null && player.setPreferredDevice(target)
            if (phoneSpeaker != null && !preferred) error("无法选择目标播放设备")
            player.setOnCompletionListener { completed ->
                completed.release()
                if (clipPlayer === completed) clipPlayer = null
            }
            player.prepare()
            player.start()
            clipPlayer = player
            pendingPlayer = null
            toast(if (phoneSpeaker == true) "正在通过手机扬声器播放原音"
                else if (preferred) "正在通过眼镜播放原音" else "正在通过手机播放录音")
            if (phoneSpeaker != null) audioUiHandler.postDelayed({
                if (clipPlayer === player && player.routedDevice?.id != target?.id) {
                    player.stop(); player.release(); clipPlayer = null
                    toast("原音没有路由到指定设备，已停止播放")
                }
            }, 400L)
        } catch (e: Exception) {
            pendingPlayer?.release()
            toast("录音播放失败：${e.message}")
        }
    }

    private fun spinner(options: List<String>, selected: String): Spinner = Spinner(this).apply {
        adapter = ArrayAdapter(this@DemoActivity, android.R.layout.simple_spinner_dropdown_item, options)
        setSelection(options.indexOf(selected).coerceAtLeast(0))
        background = round(Color.WHITE, 12f, border)
        setPadding(dp(9), 0, dp(9), 0)
    }

    private fun card(parent: LinearLayout): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = round(Color.WHITE, 18f, border)
        parent.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(12) })
    }

    private fun row(parent: LinearLayout): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        parent.addView(this, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8); bottomMargin = dp(8) })
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false): TextView = TextView(this).apply {
        text = value; textSize = size; setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(3), 0, dp(5))
    }

    private fun input(hint: String, lines: Int): EditText = EditText(this).apply {
        this.hint = hint; textSize = 14f; setTextColor(ink); setHintTextColor(muted)
        minLines = lines; maxLines = maxOf(lines, 5); gravity = Gravity.TOP
        background = round(bg, 12f, border)
        setPadding(dp(12), dp(12), dp(12), dp(12))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8); bottomMargin = dp(8) }
    }

    private fun button(label: String, primary: Boolean, click: () -> Unit): Button = Button(this).apply {
        text = label; textSize = 13f; isAllCaps = false; minHeight = dp(42); minimumHeight = dp(42)
        setTextColor(if (primary) Color.WHITE else teal)
        background = round(if (primary) teal else pale, 12f)
        setPadding(dp(12), 0, dp(12), 0)
        setOnClickListener { click() }
    }

    private fun backLink(label: String, click: () -> Unit): TextView = text(label, 14f, teal, true).apply {
        setPadding(dp(4), dp(10), dp(4), dp(14))
        minimumHeight = dp(48)
        setOnClickListener { click() }
    }

    private fun round(color: Int, radius: Float, stroke: Int? = null): GradientDrawable = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius.toInt()).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            81 -> try {
                val name = contentResolver.query(uri, null, null, null, null)?.use { cursor: Cursor ->
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (cursor.moveToFirst() && index >= 0) cursor.getString(index) else null
                } ?: uri.lastPathSegment ?: "资料.txt"
                knowledge.import(uri, name)
                toast("已导入 $name"); buildContent()
            } catch (e: Exception) { toast("导入失败：${e.message}") }
            82 -> try {
                contentResolver.openOutputStream(uri)?.use {
                    it.write(exportText.toByteArray(Charsets.UTF_8))
                } ?: error("无法写入选定的文档位置")
                toast("文本已导出")
            } catch (e: Exception) { toast("导出失败：${e.message}") }
            83 -> try {
                MeetingPdfExporter.export(this, uri, DemoHub.meetingSummary, DemoHub.meetingEntries)
                toast("会议纪要 PDF 已导出")
            } catch (e: Exception) { toast("PDF 导出失败：${e.message}") }
        }
    }
}
