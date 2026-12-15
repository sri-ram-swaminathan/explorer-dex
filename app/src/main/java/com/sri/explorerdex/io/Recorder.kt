package com.sri.explorerdex.io

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.abs

/** Push-to-talk recorder: 16 kHz mono 16-bit WAV, the format Gemma's audio encoder expects. */
class Recorder {
    private val rate = 16000
    @Volatile private var running = false
    private var worker: Thread? = null
    private val pcm = ByteArrayOutputStream()
    @Volatile var level = 0f
        private set

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        pcm.reset()
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, min * 4)
        running = true
        rec.startRecording()
        worker = thread(name = "recorder") {
            val buf = ShortArray(min)
            val bytes = ByteBuffer.allocate(min * 2).order(ByteOrder.LITTLE_ENDIAN)
            while (running && pcm.size() < rate * 2 * 30) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                bytes.clear()
                var peak = 0
                for (i in 0 until n) { bytes.putShort(buf[i]); peak = maxOf(peak, abs(buf[i].toInt())) }
                pcm.write(bytes.array(), 0, n * 2)
                level = peak / 32768f
            }
            rec.stop(); rec.release()
        }
    }

    /** Stops and writes a WAV. Returns null for accidental taps (< 0.4 s). */
    fun stop(out: File): File? {
        if (!running) return null
        running = false
        worker?.join(1500)
        level = 0f
        val data = pcm.toByteArray()
        if (data.size < rate * 2 * 0.4) return null
        out.outputStream().use { o ->
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVE".toByteArray())
            h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2)
                .putShort(2).putShort(16)
            h.put("data".toByteArray()).putInt(data.size)
            o.write(h.array()); o.write(data)
        }
        return out
    }
}
