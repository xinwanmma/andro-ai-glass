package com.example.glassdemo.nsms.plus

import android.view.View
import com.example.glassdemo.R
import android.widget.Button
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView
import com.example.glassdemo.NSConsole
import com.example.glassdemo.pb.gpass_music.command_t
import com.example.glassdemo.pb.gpass_music.conn_status_t
import com.example.glassdemo.pb.gpass_music.play_status_t
import com.example.glassdemo.pb.gpass_music.responsePB

/** 音乐页面仅负责控件与展示，发送由 PlusMusicController 协调。 */
internal class MusicView(root: View) {
    private val previous = root.findViewById<ImageButton>(R.id.btn_previous)
    private val btnPlayPause = root.findViewById<ImageButton>(R.id.btn_play_pause)
    private val next = root.findViewById<ImageButton>(R.id.btn_next)
    private val songInfo = root.findViewById<ImageButton>(R.id.btn_song_info)
    private val openApp = root.findViewById<Button>(R.id.btn_open_music_app)
    private val closeApp = root.findViewById<Button>(R.id.btn_close_music_app)
    private val textSongName = root.findViewById<TextView>(R.id.text_song_name)
    private val textArtistName = root.findViewById<TextView>(R.id.text_artist_name)
    private val seekbarProgress = root.findViewById<SeekBar>(R.id.seekbar_progress)
    private val textCurrentTime = root.findViewById<TextView>(R.id.text_current_time)
    private val textTotalTime = root.findViewById<TextView>(R.id.text_total_time)
    private val controls = listOf(previous, btnPlayPause, next, songInfo, openApp, closeApp)

    fun renderEnabled(enabled: Boolean) {
        controls.forEach { it.isEnabled = enabled; it.alpha = if (enabled) 1f else 0.4f }
    }

    fun renderPlaying(playing: Boolean) {
        btnPlayPause.setImageResource(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
    }

    fun bind(onCommand: (command_t, String) -> Unit, onTogglePlay: () -> Unit) {
        previous.setOnClickListener { onCommand(command_t.prev_track, "上一首") }
        btnPlayPause.setOnClickListener { onTogglePlay() }
        next.setOnClickListener { onCommand(command_t.next_track, "下一首") }
        songInfo.setOnClickListener { onCommand(command_t.get_song_info, "获取歌曲信息") }
        openApp.setOnClickListener { onCommand(command_t.open_music_app, "打开音乐App") }
        closeApp.setOnClickListener { onCommand(command_t.close_music_app, "关闭音乐App") }
    }

    fun renderSong(resp: responsePB) {
        if (resp.conn_status == conn_status_t.disconnected) {
            NSConsole.appendLog("经典蓝牙未连接")
            return
        }
        val isEmpty = resp.title.isNullOrEmpty() && resp.artist.isNullOrEmpty() && (resp.song_len == null || resp.song_len == 0)
        if (isEmpty) {
            textSongName.text = "未在播放"
            textArtistName.text = "--"
            seekbarProgress.progress = 0
            seekbarProgress.max = 100
            textCurrentTime.text = "00:00"
            textTotalTime.text = "00:00"
            btnPlayPause.setImageResource(android.R.drawable.ic_media_play)
            return
        }
        resp.title?.let { textSongName.text = it }
        resp.artist?.let { textArtistName.text = it }
        resp.song_len?.let { seekbarProgress.max = it; textTotalTime.text = formatTime(it) }
        resp.song_pos?.let { seekbarProgress.progress = it; textCurrentTime.text = formatTime(it) }
        when (resp.play_status) {
            play_status_t.playing -> renderPlaying(true)
            play_status_t.paused, play_status_t.stopped -> renderPlaying(false)
            else -> Unit
        }
    }

    private fun formatTime(millis: Int): String {
        val totalSeconds = millis / 1000
        return String.format("%02d:%02d", totalSeconds / 60, totalSeconds % 60)
    }
}
