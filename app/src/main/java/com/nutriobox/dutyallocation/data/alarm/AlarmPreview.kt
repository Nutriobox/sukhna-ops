package com.nutriobox.dutyallocation.data.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/** Plays a short preview of a tone on the phone (built-in generated, or custom audio). */
object AlarmPreview {
    private const val SR = 44100
    private const val PREVIEW_MS = 3000L

    suspend fun preview(context: Context, toneId: String, gain: Float, customBytes: ByteArray? = null) {
        val g = gain.coerceIn(0f, 1f).coerceAtLeast(0.05f) // audible even at 0 for preview
        if (AlarmTones.isBuiltin(toneId)) {
            withContext(Dispatchers.Default) { playPcm(generate(toneId, PREVIEW_MS), g) }
        } else {
            val bytes = customBytes ?: withContext(Dispatchers.IO) {
                AlarmStore.toneAudioB64(toneId)?.let { runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull() }
            } ?: return
            withContext(Dispatchers.IO) { playBytes(context, toneId, bytes, g) }
        }
    }

    private fun playBytes(context: Context, id: String, bytes: ByteArray, gain: Float) {
        val file = File(context.cacheDir, "preview_$id.dat")
        runCatching { file.writeBytes(bytes) }.getOrElse { return }
        val mp = MediaPlayer()
        runCatching {
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            mp.setDataSource(file.absolutePath)
            mp.setVolume(gain, gain)
            mp.setOnCompletionListener { it.release() }
            mp.setOnErrorListener { _, _, _ -> mp.release(); true }
            mp.prepare()
            mp.start()
        }.getOrElse { runCatching { mp.release() } }
    }

    private fun playPcm(samples: ShortArray, gain: Float) {
        val minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SR)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, 8192))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            track.setVolume(gain)
            track.play()
            var off = 0
            while (off < samples.size) {
                val w = track.write(samples, off, minOf(4096, samples.size - off))
                if (w <= 0) break
                off += w
            }
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    private fun samp(v: Double): Short = (Short.MAX_VALUE * v).toInt().toShort()
    private fun fade(i: Int, total: Int): Double = when {
        i < 1000 -> i / 1000.0
        i > total - 1000 -> (total - i) / 1000.0
        else -> 1.0
    }

    fun generate(toneId: String, durationMs: Long): ShortArray {
        val total = (SR * durationMs / 1000L).toInt().coerceAtLeast(1)
        val out = ShortArray(total)
        when (toneId) {
            "siren" -> {
                val period = SR / 2
                for (i in 0 until total) {
                    val hi = (i / period) % 2 == 0
                    val freq = if (hi) 900.0 else 650.0
                    out[i] = samp(0.9 * fade(i, total) * sin(2 * PI * freq * i / SR))
                }
            }
            "beep" -> {
                val on = (SR * 0.15).toInt(); val cyc = on * 2
                for (i in 0 until total) out[i] = if ((i % cyc) < on) samp(0.9 * sin(2 * PI * 1000.0 * i / SR)) else 0
            }
            "bell" -> {
                val cyc = SR
                for (i in 0 until total) {
                    val t = (i % cyc).toDouble() / SR
                    out[i] = samp(0.9 * exp(-4.0 * t) * sin(2 * PI * 880.0 * i / SR))
                }
            }
            "alarm" -> {
                val on = (SR * 0.08).toInt(); val cyc = (SR * 0.13).toInt()
                for (i in 0 until total) out[i] = if ((i % cyc) < on) samp(0.95 * sin(2 * PI * 1500.0 * i / SR)) else 0
            }
            else -> {
                var phase = 0.0; val sweep = SR * 1.3
                for (i in 0 until total) {
                    val lfo = sin(2 * PI * i / sweep)
                    val freq = 700.0 + 450.0 * lfo
                    phase += 2 * PI * freq / SR
                    out[i] = samp(0.95 * fade(i, total) * sin(phase))
                }
            }
        }
        return out
    }
}
