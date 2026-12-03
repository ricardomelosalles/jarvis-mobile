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
    private var ultimaVoz = 0L
    private var falou = false
    private var piso = -1.0                  // ruído de fundo, medido durante a gravação

    private const val SILENCIO_FIM = 2000L   // silêncio depois de falar que encerra a gravação
    private const val ESPERA_MAX = 8000L     // se não falar nada nesse tempo, cancela
    private const val DURACAO_MAX = 60000L   // no máximo 1 minuto

    fun gravando() = gravador != null

    // Termina na hora (toque na tela ou no botão do fone). Devolve true se estava gravando.
    fun finalizar(): Boolean {
        if (gravador == null) return false
        main.post { parar(falou) }
        return true
    }

    fun iniciar(context: Context, viaFone: Boolean, aoTerminar: (File?, Int) -> Unit) {
        cancelar()
        this.aoTerminar = aoTerminar
        val pasta = File(context.cacheDir, "audios").apply { mkdirs() }
        pasta.listFiles()?.forEach { it.delete() }
        val opus = Build.VERSION.SDK_INT >= 29
        val f = File(pasta, "jarvis_" + System.currentTimeMillis() + if (opus) ".ogg" else ".m4a")
        arquivo = f
        bip(viaFone)
        // começa a gravar logo depois do bip, para o bip não entrar no áudio
        main.postDelayed({ comecar(context, viaFone, f, opus) }, 400L)
    }

    private fun comecar(context: Context, viaFone: Boolean, f: File, opus: Boolean) {
        if (aoTerminar == null) return
        try {
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
            r.setAudioSource(if (viaFone) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.MIC)
            if (opus) {
                r.setOutputFormat(MediaRecorder.OutputFormat.OGG)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
            } else {
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            }
            r.setAudioSamplingRate(16000)
            r.setAudioEncodingBitRate(32000)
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
        ultimaVoz = inicio
        falou = false
        piso = -1.0
        main.postDelayed(vigiar, 300L)
    }

    private val vigiar = object : Runnable {
        override fun run() {
            val r = gravador ?: return
            val agora = SystemClock.elapsedRealtime()
            val volume = (try { r.maxAmplitude } catch (e: Exception) { 0 }).toDouble()
            // O ruído de fundo se ajusta sozinho: desce rápido e sobe devagar
            if (volume > 0) {
                piso = if (piso < 0 || volume < piso) volume else piso + (volume - piso) * 0.03
            }
            val limiar = maxOf(piso * 2.5, 1200.0)
            if (volume > limiar) {
                falou = true
                ultimaVoz = agora
            }
            when {
                !falou && agora - inicio > ESPERA_MAX -> parar(false)
                falou && agora - ultimaVoz > SILENCIO_FIM -> parar(true)
                agora - inicio > DURACAO_MAX -> parar(true)
                else -> main.postDelayed(this, 200L)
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
