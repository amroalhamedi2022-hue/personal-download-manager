package com.abdownloadmanager.shared.util.notification

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import kotlin.math.*

/** Original short, quiet synthesized tones. Generated only on demand, no
 * packaged music, continuous service, network, or long-lived audio buffers. */
object HyperGetSoundPack {
    const val PREFIX = "hyperget://sound/"
    val choices = linkedMapOf("Mist" to "${PREFIX}mist","Glass" to "${PREFIX}glass",
        "Dawn" to "${PREFIX}dawn","Bloom" to "${PREFIX}bloom",
        "Soft alert" to "${PREFIX}alert","Quiet pulse" to "${PREFIX}pulse",
        "Silent" to "${PREFIX}silent")
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var track: AudioTrack? = null
    private const val RATE = 24000

    fun samples(source: String): ShortArray? {
        val tones = when (source.removePrefix(PREFIX)) {
            "mist" -> doubleArrayOf(523.25,659.25)
            "glass" -> doubleArrayOf(659.25,783.99)
            "dawn" -> doubleArrayOf(440.0,554.37,659.25)
            "bloom" -> doubleArrayOf(523.25,659.25,783.99)
            "alert" -> doubleArrayOf(440.0,349.23)
            "pulse" -> doubleArrayOf(392.0)
            else -> return null
        }
        val length = (RATE * .44).toInt()
        val offset = (RATE * .12).toInt()
        return ShortArray(length+(tones.size-1)*offset) { i ->
            var value = 0.0
            for ((j,f) in tones.withIndex()) {
                val t = (i-j*offset).toDouble()/RATE
                if (t < 0 || t >= .44) continue
                val envelope = min(1.0,t/.026) * exp(-t*7.0) * min(1.0,(.44-t)/.08)
                value += .10*envelope*(sin(2*PI*f*t)+.17*sin(2*PI*f*2*t))
            }
            (value*32767).toInt().coerceIn(-32768,32767).toShort()
        }
    }
    fun stop() {
        handler.post {
            track?.let { runCatching { it.stop() }; it.release() }
            track=null
        }
    }
    fun play(source: String) {
        handler.post {
            track?.let { runCatching { it.stop() }; it.release() }
            track=null
            val pcm = samples(source) ?: return@post
            var created: AudioTrack? = null
            try {
                val t = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(pcm.size*2).setTransferMode(AudioTrack.MODE_STATIC).build()
                created=t
                check(t.state==AudioTrack.STATE_INITIALIZED)
                check(t.write(pcm,0,pcm.size)==pcm.size)
                track=t
                t.play()
                handler.postDelayed({
                    if (track===t) {
                        track=null
                        runCatching { t.stop() }; t.release()
                    }
                },pcm.size*1000L/RATE+150)
            } catch (_: Exception) {
                if (track===created) track=null
                created?.release()
            }
        }
    }
}
