package com.jarvis.mobile

import android.content.Context
import android.media.AudioManager
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File

// Grava o áudio do WhatsApp e para sozinho quando o Ricardo fica em silêncio
object Gravador {
    private val main = Handler(Looper.getMainLooper())
    private var gravador: MediaRecorder? = null
    private var arquivo: File? = null
    private var aoTerminar: ((File?, Int) -> Unit)? = null
    private var inicio = 0L
    private var detector = DetectorDeVoz() // decide quando o recado terminou (testado em Regras.kt)

    fun gravando() = gravador != null

    // Termina na hora (toque na tela ou no botão do fone). Devolve true se estava gravando.
    // Quem toca para terminar quer enviar: guarda o áudio se já tiver mais de 1,5 s.
    fun finalizar(): Boolean {
        if (gravador == null) return false
        val manter = detector.falou || SystemClock.elapsedRealtime() - inicio > 1500L
        main.post { parar(manter) }
        return true
    }

    fun iniciar(context: Context, viaFone: Boolean, aoTerminar: (File?, Int) -> Unit) {
        cancelar()
        this.aoTerminar = aoTerminar
        val pasta = File(context.cacheDir, "audios").apply { mkdirs() }
        pasta.listFiles()?.forEach { it.delete() }
        // M4A (AAC): toca em qualquer celular, Android ou iPhone
        val f = File(pasta, "jarvis_" + System.currentTimeMillis() + ".m4a")
        arquivo = f
        bip(viaFone)
        // começa a gravar logo depois do bip, para o bip não entrar no áudio
        main.postDelayed({ comecar(context, viaFone, f) }, 400L)
    }

    private fun comecar(context: Context, viaFone: Boolean, f: File) {
        if (aoTerminar == null) return
        try {
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
            r.setAudioSource(if (viaFone) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(44100)
            r.setAudioEncodingBitRate(64000)
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
            gravador = r
        } catch (e: Exception) {
            gravador = null
            f.delete()
            terminar(null, 0)
            return
        }
        inicio = SystemClock.elapsedRealtime()
        detector = DetectorDeVoz()
        main.postDelayed(vigiar, 300L)
    }

    // Lê o volume a cada 200 ms e pergunta ao detector se o recado acabou
    private val vigiar = object : Runnable {
        override fun run() {
            val r = gravador ?: return
            val volume = (try { r.maxAmplitude } catch (e: Exception) { 0 }).toDouble()
            when (detector.ler(volume, SystemClock.elapsedRealtime() - inicio)) {
                DetectorDeVoz.Estado.SEM_VOZ -> parar(false)
                DetectorDeVoz.Estado.TERMINOU -> parar(true)
                DetectorDeVoz.Estado.CONTINUA -> main.postDelayed(this, 200L)
            }
        }
    }

    // Termina a gravação: manter = true envia para confirmação, false descarta
    private fun parar(manter: Boolean) {
        main.removeCallbacks(vigiar)
        val r = gravador ?: return
        gravador = null
        val segundos = ((SystemClock.elapsedRealtime() - inicio) / 1000).toInt().coerceAtLeast(1)
        val ok = try { r.stop(); true } catch (e: Exception) { false }
        r.release()
        val f = arquivo
        if (manter && ok && f != null && f.length() > 0) {
            terminar(f, segundos)
        } else {
            f?.delete()
            terminar(null, 0)
        }
    }

    // Cancela sem avisar ninguém (quando o JARVIS é pausado)
    fun cancelar() {
        aoTerminar = null
        main.removeCallbacksAndMessages(null)
        val r = gravador ?: return
        gravador = null
        try { r.stop() } catch (e: Exception) {}
        r.release()
        arquivo?.delete()
    }

    private fun terminar(f: File?, segundos: Int) {
        val cb = aoTerminar
        aoTerminar = null
        cb?.invoke(f, segundos)
    }

    private fun bip(viaFone: Boolean) {
        try {
            val tom = ToneGenerator(
                if (viaFone) AudioManager.STREAM_VOICE_CALL else AudioManager.STREAM_MUSIC, 80
            )
            tom.startTone(ToneGenerator.TONE_PROP_BEEP, 200)
            main.postDelayed({ tom.release() }, 500L)
        } catch (e: Exception) {}
    }
}
