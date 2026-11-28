package com.gesturearena

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Свои звуки: запись с микрофона или файл из папки sounds. Один звук на один жест. */
class CustomStore(private val ctx: Context, private val prefs: SharedPreferences) {
    val slots = listOf(
        GestureType.JAB, GestureType.SLAP, GestureType.SWING,
        GestureType.TOSS, GestureType.COMBO, GestureType.SHAKE
    )

    fun slotName(t: GestureType) = when (t) {
        GestureType.JAB -> "Рывок / отдача кистью"
        GestureType.SLAP -> "Хлопок в сторону"
        GestureType.SWING -> "Взмах"
        GestureType.TOSS -> "Бросок вниз"
        GestureType.COMBO -> "Два рывка"
        GestureType.SHAKE -> "Тряска"
        GestureType.TWIST -> "Кручение"
    }

    var status by mutableStateOf("")
    private var version by mutableIntStateOf(0)   // чтобы экран обновлялся
    private val main = Handler(Looper.getMainLooper())

    private val dir: File get() = File(ctx.filesDir, "custom").also { it.mkdirs() }
    val importDir: File? get() = ctx.getExternalFilesDir("sounds")?.also { it.mkdirs() }

    fun path(t: GestureType): String? =
        prefs.getString("slot_${t.name}", null)?.takeIf { File(it).exists() }

    fun has(t: GestureType): Boolean { version; return path(t) != null }

    fun importable(): List<File> =
        importDir?.listFiles { f -> f.isFile && f.extension.lowercase() in EXT }?.sortedBy { it.name } ?: emptyList()

    private fun setPath(t: GestureType, f: File?) {
        prefs.edit().apply {
            if (f == null) remove("slot_${t.name}") else putString("slot_${t.name}", f.absolutePath)
        }.apply()
        version++
    }

    fun clear(t: GestureType) {
        dir.listFiles { f -> f.nameWithoutExtension == t.name }?.forEach { it.delete() }
        setPath(t, null)
        status = ""
    }

    fun import(t: GestureType, src: File): Boolean = try {
        dir.listFiles { f -> f.nameWithoutExtension == t.name }?.forEach { it.delete() }
        val dst = File(dir, "${t.name}.${src.extension.lowercase()}")
        src.copyTo(dst, overwrite = true)
        setPath(t, dst)
        true
    } catch (e: Exception) {
        false
    }

    /** Запись с микрофона: seconds секунд, 22 кГц, моно. Тишина в начале обрезается, громкость выравнивается. */
    @SuppressLint("MissingPermission")
    fun record(t: GestureType, seconds: Int, onDone: (Boolean) -> Unit) {
        Thread {
            val rate = 22050
            val total = rate * seconds
            val pcm = ShortArray(total)
            var n = 0
            var rec: AudioRecord? = null
            try {
                val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                rec = AudioRecord(
                    MediaRecorder.AudioSource.MIC, rate,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, rate)
                )
                if (rec.state == AudioRecord.STATE_INITIALIZED) {
                    rec.startRecording()
                    var lastSec = -1
                    while (n < total) {
                        val r = rec.read(pcm, n, minOf(4096, total - n))
                        if (r <= 0) break
                        n += r
                        val left = seconds - n / rate
                        if (left != lastSec) { lastSec = left; main.post { status = "🎙 Говори! ещё ${left}с" } }
                    }
                }
            } catch (e: Exception) {
                // оставляем n как есть
            } finally {
                try { rec?.stop() } catch (e: Exception) {}
                rec?.release()
            }

            var ok = n > rate / 4
            var file: File? = null
            if (ok) {
                var peak = 1
                for (i in 0 until n) peak = maxOf(peak, abs(pcm[i].toInt()))
                var from = 0
                while (from < n && abs(pcm[from].toInt()) < peak * 0.15) from++
                from = maxOf(0, from - 2000)
                var to = n
                while (to > from && abs(pcm[to - 1].toInt()) < peak * 0.08) to--
                to = minOf(n, to + 4000)
                val gain = 0.9f * 32767f / peak
                for (i in from until to) pcm[i] = (pcm[i] * gain).toInt().coerceIn(-32767, 32767).toShort()
                try {
                    dir.listFiles { f -> f.nameWithoutExtension == t.name }?.forEach { it.delete() }
                    file = File(dir, "${t.name}.wav")
                    writeWav(file, pcm, from, to, rate)
                } catch (e: Exception) {
                    ok = false
                }
            }
            main.post {
                if (ok && file != null) {
                    setPath(t, file)
                    status = "✔ Записано"
                } else {
                    status = "Не вышло (нет доступа к микрофону?)"
                }
                onDone(ok)
            }
        }.start()
    }

    private fun writeWav(file: File, pcm: ShortArray, from: Int, to: Int, rate: Int) {
        val len = (to - from) * 2
        val bb = ByteBuffer.allocate(44 + len).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()); bb.putInt(36 + len); bb.put("WAVE".toByteArray())
        bb.put("fmt ".toByteArray()); bb.putInt(16); bb.putShort(1); bb.putShort(1)
        bb.putInt(rate); bb.putInt(rate * 2); bb.putShort(2); bb.putShort(16)
        bb.put("data".toByteArray()); bb.putInt(len)
        for (i in from until to) bb.putShort(pcm[i])
        file.writeBytes(bb.array())
    }

    companion object {
        val EXT = setOf("wav", "mp3", "ogg", "m4a", "aac")
    }
}
