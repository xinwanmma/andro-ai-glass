package com.example.glassdemo.nsms.plus

import android.view.View
import com.antgroup.glasses.nearsome.api.NSMSApi
import com.antgroup.glasses.nearsome.nsms.BizEvent
import com.antgroup.glasses.nearsome.utils.Logger
import com.example.glassdemo.NSConsole
import com.example.glassdemo.nsms.DemoLinkMode
import com.example.glassdemo.nsms.NSMSModel
import com.example.glassdemo.pb.gpass_music.command_t
import com.example.glassdemo.pb.gpass_music.conn_status_t
import com.example.glassdemo.pb.gpass_music.play_status_t
import com.example.glassdemo.pb.gpass_music.requestPB
import com.example.glassdemo.pb.gpass_music.responsePB
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf

/** 仅 Plus 使用的音乐控制与歌曲同步，不参与连接或绑定流程。 */
@OptIn(ExperimentalSerializationApi::class)
internal class PlusMusicController(private val model: NSMSModel) {
    private companion object { const val TAG = "PlusMusicController" }
    private var view: MusicView? = null
    private var syncDeviceId: String? = null

    fun bind(root: View) {
        view = MusicView(root).also { it.bind(::sendMusicCommand, ::togglePlay) }
        render()
    }

    fun dispose() {
        view = null
        syncDeviceId = null
    }

    fun render() {
        view?.renderEnabled(model.mode == DemoLinkMode.PLUS && model.canSend)
        view?.renderPlaying(model.isPlaying)
        // 连接可先于绑定回调到达，只有绑定+连接均就绪时才开启同步。
        if (model.mode == DemoLinkMode.PLUS && model.canSend) {
            if (syncDeviceId != model.connectedDeviceId) {
                syncDeviceId = model.connectedDeviceId
                sendMusicCommand(command_t.song_ntf_enable, "开启歌曲信息同步")
            }
        } else syncDeviceId = null
    }

    private fun togglePlay() {
        if (model.mode != DemoLinkMode.PLUS || !model.canSend) return
        model.isPlaying = !model.isPlaying
        view?.renderPlaying(model.isPlaying)
        sendMusicCommand(if (model.isPlaying) command_t.play else command_t.pause, if (model.isPlaying) "播放" else "暂停")
    }

    fun onReceived(resp: responsePB) {
        if (resp.conn_status != conn_status_t.disconnected) {
            val empty = resp.title.isNullOrEmpty() && resp.artist.isNullOrEmpty() && (resp.song_len == null || resp.song_len == 0)
            model.isPlaying = when {
                empty -> false
                resp.play_status == play_status_t.playing -> true
                resp.play_status == play_status_t.paused || resp.play_status == play_status_t.stopped -> false
                else -> model.isPlaying
            }
        }
        view?.renderSong(resp)
    }

    private fun sendMusicCommand(command: command_t, actionDesc: String) {
        if (model.mode != DemoLinkMode.PLUS) return
        val deviceId = model.connectedDeviceId
        if (deviceId == null || !model.canSend) {
            NSConsole.appendLog("⚠️ $actionDesc 失败：请先在蓝牙模块连接设备")
            return
        }
        try {
            val result = NSMSApi.shared.sendData(deviceId, BizEvent.BIZ_CODE_MUSIC, ProtoBuf.encodeToByteArray(requestPB(command)))
            NSConsole.appendLog("🎵 $actionDesc · $result")
        } catch (e: Exception) {
            Logger.e(TAG, "$actionDesc 失败", e)
            NSConsole.appendLog("❌ $actionDesc 失败: ${e.message}")
        }
    }

}
