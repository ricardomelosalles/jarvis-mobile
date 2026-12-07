package com.jarvis.mobile

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.SpeakerModel

// Ouve o microfone esperando o "Jarvis" (sem internet).
// Além de passar o som para o reconhecedor, guarda o volume de cada pedacinho de 20 ms:
// é assim que o JARVIS sabe se o "Jarvis" foi dito sozinho ou se era o pedaço de uma conversa.
// Com o modelo de voz, cada frase também traz a "impressão da voz" (para reconhecer só o Ricardo).
class Escuta(
    private val modelo: Model,
    private val voz: SpeakerModel? = null,
    // Chamado no fundo (fora da tela) a cada frase que o reconhecedor fecha
    private val aoOuvir: (json: String, volume: Regras.VolumeOuvido) -> Unit,
    private val aoErro: (String) -> Unit
) {
    @Volatile private var ativa = true
    private var anterior: Escuta? = null
    private val volume = Regras.VolumeOuvido()
    private val linha = Thread({ rodar() }, "jarvis-escuta")

    // Começa a ouvir; se havia uma escuta anterior, espera ela soltar o microfone primeiro
    fun iniciar(anterior: Escuta?) {
        this.anterior = anterior
        linha.start()
    }

    // Para na hora, sem travar a tela: o microfone é solto no fundo em no máximo 0,2 s
    fun parar() {
        ativa = false
    }

    @SuppressLint("MissingPermission")
    private fun rodar() {
        try { anterior?.linha?.join(1500) } catch (e: InterruptedException) {}
        anterior = null
        if (!ativa) return
        var reconhecedor: Recognizer? = null
        var mic: AudioRecord? = null
        try {
            val rec = Recognizer(modelo, TAXA.toFloat(), "[\"jarvis\", \"[unk]\"]")
            reconhecedor = rec
            rec.setWords(true)
            if (voz != null) try { rec.setSpeakerModel(voz) } catch (e: Throwable) {}
            // Fecha a frase 0,25 s depois do fim da fala (o padrão era 0,5 s) e nunca deixa
            // uma frase passar de 4 s (com barulho contínuo ela podia ficar aberta por 20 s)
            try { rec.setEndpointerDelays(5f, 0.25f, 4f) } catch (e: Throwable) {}

            val bloco = TAXA / 5 // 0,2 s, como o leitor original do Vosk
            // O reconhecimento do comando (Google) pode levar um instante para soltar o microfone:
            // tenta abrir até 6 vezes, com 0,3 s entre as tentativas, antes de avisar que está ocupado
            var m: AudioRecord? = null
            for (tentativa in 1..6) {
                if (!ativa) return
                m = abrirMicrofone(bloco)
                if (m != null) break
                try { Thread.sleep(300) } catch (e: InterruptedException) { return }
            }
            if (m == null) {
                if (ativa) aoErro("O microfone está ocupado por outro app.")
                return
            }
            mic = m
            val som = ShortArray(bloco)
            while (ativa) {
                val n = m.read(som, 0, bloco)
                if (n < 0) {
                    if (ativa) aoErro("O microfone parou (erro $n).")
                    break
                }
                if (n == 0) continue
                volume.adicionar(som, n)
                if (rec.acceptWaveForm(som, n) && ativa) aoOuvir(rec.result, volume)
            }
        } catch (e: Exception) {
            if (ativa) aoErro(e.message ?: "erro no microfone")
        } finally {
            try { mic?.stop() } catch (e: Exception) {}
            try { mic?.release() } catch (e: Exception) {}
            try { reconhecedor?.close() } catch (e: Exception) {}
        }
    }

    // Abre e liga o microfone; devolve null se ele ainda estiver ocupado
    @SuppressLint("MissingPermission")
    private fun abrirMicrofone(bloco: Int): AudioRecord? {
        val minimo = AudioRecord.getMinBufferSize(TAXA, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val m = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION, TAXA,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(bloco * 4, minimo)
            )
        } catch (e: Exception) {
            return null
        }
        if (m.state != AudioRecord.STATE_INITIALIZED) {
            m.release()
            return null
        }
        try { m.startRecording() } catch (e: Exception) {}
        if (m.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            m.release()
            return null
        }
        return m
    }

    companion object {
        private const val TAXA = 16000
    }
}
