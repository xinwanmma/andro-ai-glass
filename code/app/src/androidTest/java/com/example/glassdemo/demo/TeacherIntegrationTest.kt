package com.example.glassdemo.demo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in for a connected course device. Exercises real APIs with fictional inputs only. */
@RunWith(AndroidJUnit4::class)
class TeacherIntegrationTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val context = instrument.targetContext
    private val settings by lazy { DemoSettings(context) }

    @Before fun prepare() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("courseTest") == "true")
        assertEquals("spark-x2.6-4b", settings.defaultModel()?.second)
    }

    @Test fun configuration() {
        assertEquals("com.nyit.glasses.teacher", context.packageName)
        for (module in listOf(DemoModule.CHAT, DemoModule.ASSISTANT, DemoModule.MEETING)) {
            assertEquals("spark-x2.6-4b", settings.selectedModel(module)?.second)
        }
        assertEquals("qwen4-max", settings.visionModel()?.second)
        assertTrue(settings.aiuiAppId.isNotBlank() && settings.aiuiKey.isNotBlank())
        val a = settings.agentConfig("han")!!
        val b = settings.agentConfig("rose")!!
        assertTrue(a.userId != b.userId && a.apiKey != b.apiKey)
    }

    private fun ask(module: DemoModule, system: String, query: String): String {
        val (p,m) = requireNotNull(settings.selectedModel(module))
        return ModelClient().complete(p, m, listOf(ModelClient.Message("system", system),
            ModelClient.Message("user", query)))
    }

    @Test fun chatWithExhibit() {
        val q = "月季展台在哪里？"
        val notes = KnowledgeBase(context).search(q)
        assertTrue(notes.contains("东厅"))
        assertTrue(ask(DemoModule.CHAT, "请根据以下展台资料回答。\n$notes", q).contains("东厅"))
    }

    @Test fun imageWithGeneratedTestPattern() {
        val pic = Bitmap.createBitmap(256, 192, Bitmap.Config.ARGB_8888)
        pic.eraseColor(Color.WHITE)
        Canvas(pic).drawCircle(128f, 96f, 66f, Paint().apply { color = Color.BLUE })
        val bytes = ByteArrayOutputStream().apply { pic.compress(Bitmap.CompressFormat.PNG, 100, this) }
        pic.recycle()
        val (p,m) = requireNotNull(settings.visionModel())
        val v = ModelClient().completeVision(p,m,"白底上的图形是什么颜色和形状？",bytes.toByteArray(),"png")
        assertTrue("图形回答缺少颜色或形状", v.contains("蓝") && v.contains("圆"))
    }

    @Test fun planAlarmWithoutExecuting() {
        val q = "帮我设一个明天早上七点半的闹钟"
        val plan = PhoneIntentPlanner.parse(ask(DemoModule.ASSISTANT, PhoneIntentPlanner.instruction,q),q)
        assertEquals("alarm", plan.action?.kind)
        assertTrue(plan.action?.value?.contains("7:30")==true)
    }

    @Test fun meetingFromSampleTranscript() {
        val summary = ask(DemoModule.MEETING,
            "根据录音转写生成会议摘要、讨论要点、决定事项、待办事项。不要编造。", 
            "经讨论决定，由小林在周五提交展厅导览图。")
        assertTrue(summary.contains("小林") && summary.contains("导览图") && summary.contains("周五"))
    }

    @Test fun independentGuides() {
        val client = DifyAgentClient()
        fun fresh(id: String, name: String): DemoSettings.AgentConfig {
            val cfg = requireNotNull(settings.agentConfig(id))
            assertEquals(name, client.info(cfg.baseUrl, cfg.apiKey).name)
            return cfg.copy(userId="teacher-check-"+UUID.randomUUID(), conversationId="")
        }
        val a = fresh("han","汉画像石讲解")
        val b = fresh("rose","月季展位查询")
        val first = client.chat(a,"什么是汉画像石？")
        assertTrue(first.text.contains("汉") && first.conversationId.isNotBlank())
        val other = client.chat(b,"月季展位在哪个展厅？")
        assertTrue(other.text.replace(" ","").contains("展厅1"))
        assertTrue(other.conversationId.isNotBlank() && other.conversationId != first.conversationId)
        val next=client.chat(a.copy(conversationId=first.conversationId),"它有什么特点？",
            listOf(DemoSettings.AgentTurn("什么是汉画像石？",first.text)))
        assertEquals(first.conversationId,next.conversationId)
        assertTrue(next.text.isNotBlank() && !next.text.contains("月季"))
    }

    @Test fun speechCloudHandshakeWithoutRecording() {
        val ready=CountDownLatch(1)
        val speech = AiuiSpeechEngine(context,settings,onText={},onStatus={},
            onRecognitionStatus={ if (it.startsWith("AIUI 云端已连接")) ready.countDown() },
            onPlaybackStatus={},onSkill={})
        try {
            instrument.runOnMainSync { assertTrue("AIUI 启动失败",speech.start()) }
            assertTrue("AIUI 未连上云端",ready.await(20,TimeUnit.SECONDS))
        } finally { instrument.runOnMainSync { speech.stop() } }
    }
}
