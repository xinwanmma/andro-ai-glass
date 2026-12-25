package com.example.glassdemo.demo

import android.content.Context
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Saves the SDK's original 16 kHz mono PCM as a playable WAV file. */
class PcmClipRecorder(private val context: Context) {
    data class Clip(val path: String, val durationMs: Long)

    private var file: File? = null
    private var output: RandomAccessFile? = null
    private var bytes = 0
    private val maxBytes = 60 * 16_000 * 2

    @Synchronized fun start() {
        discard()
        val directory = File(context.cacheDir, "voice_messages").apply { mkdirs() }
        file = File.createTempFile("glasses_", ".wav", directory)
        output = RandomAccessFile(file, "rw").apply { write(ByteArray(44)) }
        bytes = 0
    }

    @Synchronized fun append(pcm: ByteArray) {
        val recorder = output ?: return
        val size = minOf(pcm.size, maxBytes - bytes) and -2
        if (size <= 0) return
        recorder.write(pcm, 0, size)
        bytes += size
    }

    @Synchronized fun durationMs(): Long = bytes.toLong() * 1000 / 32_000

    @Synchronized fun finish(): Clip? {
        val recorder = output ?: return null
        val path = file
        output = null
        file = null
        if (bytes == 0 || path == null) {
            recorder.close()
            path?.delete()
            return null
        }
        recorder.seek(0)
        recorder.write(wavHeader(bytes))
        recorder.close()
        return Clip(path.absolutePath, bytes.toLong() * 1000 / 32_000)
    }

    @Synchronized fun discard() {
        output?.close()
        output = null
        file?.delete()
        file = null
        bytes = 0
    }

    private fun wavHeader(dataBytes: Int): ByteArray = ByteBuffer.allocate(44)
        .order(ByteOrder.LITTLE_ENDIAN)
        .put("RIFF".toByteArray(Charsets.US_ASCII))
        .putInt(36 + dataBytes)
        .put("WAVE".toByteArray(Charsets.US_ASCII))
        .put("fmt ".toByteArray(Charsets.US_ASCII))
        .putInt(16)
        .putShort(1)
        .putShort(1)
        .putInt(16_000)
        .putInt(32_000)
        .putShort(2)
        .putShort(16)
        .put("data".toByteArray(Charsets.US_ASCII))
        .putInt(dataBytes)
        .array()
}
