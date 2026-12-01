package com.jarvis.mobile

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.SpeechService
import org.vosk.android.StorageService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.speech.RecognitionListener as OuvinteAndroid
import org.vosk.android.RecognitionListener as OuvinteVosk

class Assistente(
    private val context: Context,
    private val aoMudarEstado: (EstadoJarvis) -> Unit,
    private val aoMostrar: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val ptBR = Locale("pt", "BR")

    private var modelo: Model? = null
    private var vigia: SpeechService? = null
    private var reconhecedor: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsPronto = false

    private var ocupado = false
    private var pausado = false
    private var ultimaFala = ""
    private var falaPendente: String? = null
    private var contadorFalas = 0

    fun iniciar() {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = ptBR
                tts?.setPitch(0.8f)
                tts?.setSpeechRate(0.95f)
                escolherVozMasculina()
                ttsPronto = true
            }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { main.post { concluirFala(id) } }
            override fun onError(id: String?) { main.post { concluirFala(id) } }
        })

        aoMudarEstado(EstadoJarvis.ESPERA)
        aoMostrar("Preparando a palavra \"Jarvis\"...")
        StorageService.unpack(context, "model-en-us", "model",
            { m ->
                modelo = m
                aoMostrar("")
                ouvirPalavra()
            },
            { e -> aoMostrar("Erro ao preparar o \"Jarvis\": ${e.message}") }
        )
    }

    // Chamado ao tocar na barra ou ao ouvir "Jarvis"
    fun acordar() {
        if (ocupado || pausado) return
        ocupado = true
        pararVigia()
        aoMudarEstado(EstadoJarvis.RESPONDENDO)
        falar("Sim?", ID_CHAMADA)
    }

    fun pausar() {
        pausado = true
        ocupado = false
        falaPendente = null
        pararVigia()
        reconhecedor?.cancel()
        tts?.stop()
        aoMudarEstado(EstadoJarvis.ESPERA)
    }

    fun retomar() {
        pausado = false
        ouvirPalavra()
    }

    fun encerrar() {
        pausar()
        reconhecedor?.destroy()
        reconhecedor = null
        tts?.shutdown()
        modelo?.close()
        modelo = null
    }

    // ---------- 1) Esperando a palavra "Jarvis" (sem internet) ----------

    private fun ouvirPalavra() {
        val m = modelo ?: return
        if (pausado || ocupado) return
        pararVigia()
        try {
            val rec = Recognizer(m, 16000f, "[\"jarvis\", \"[unk]\"]")
            vigia = SpeechService(rec, 16000f).also { it.startListening(ouvinteVosk) }
            aoMudarEstado(EstadoJarvis.AGUARDANDO)
        } catch (e: Exception) {
            aoMostrar("Erro no microfone: ${e.message}")
        }
    }

    private val ouvinteVosk = object : OuvinteVosk {
        override fun onPartialResult(hipotese: String?) { verificar(hipotese, "partial") }
        override fun onResult(hipotese: String?) { verificar(hipotese, "text") }
        override fun onFinalResult(hipotese: String?) {}
        override fun onError(e: Exception?) { aoMostrar("Erro: ${e?.message}") }
        override fun onTimeout() {}
    }

    private fun verificar(json: String?, campo: String) {
        if (json == null) return
        val texto = try { JSONObject(json).optString(campo) } catch (e: Exception) { "" }
        if (texto.contains("jarvis")) main.post { acordar() }
    }

    private fun pararVigia() {
        vigia?.stop()
        vigia?.shutdown()
        vigia = null
    }

    // ---------- 2) Ouvindo o comando (reconhecimento do Google, pt-BR) ----------

    private fun ouvirComando() {
        if (pausado) return
        aoMudarEstado(EstadoJarvis.OUVINDO)
        val r = reconhecedor ?: criarReconhecedor().also { reconhecedor = it }
        r.setRecognitionListener(object : OuvinteAndroid {
            override fun onReadyForSpeech(params: Bundle?) { aoMostrar("Pode falar...") }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { aoMudarEstado(EstadoJarvis.INTERPRETANDO) }
            override fun onError(error: Int) {
                aoMostrar(descreverErro(error) + "\nDiga \"Jarvis\" de novo.")
                reconhecedor?.destroy()
                reconhecedor = null
                ocupado = false
                ouvirPalavra()
            }
            override fun onResults(results: Bundle?) {
                val fala = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                ultimaFala = fala
                aoMudarEstado(EstadoJarvis.EXECUTANDO)
                responder(pensar(fala))
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
        }
        r.startListening(intent)
    }

    // Usa o reconhecimento do Google se existir (na Xiaomi o padrão pode ser outro)
    private fun criarReconhecedor(): SpeechRecognizer {
        val servicos = context.packageManager.queryIntentServices(
            Intent("android.speech.RecognitionService"), 0
        )
        val google = servicos.firstOrNull { it.serviceInfo.packageName == "com.google.android.googlequicksearchbox" }
        return if (google != null) {
            SpeechRecognizer.createSpeechRecognizer(
                context, ComponentName(google.serviceInfo.packageName, google.serviceInfo.name)
            )
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
    }

    private fun descreverErro(codigo: Int): String = when (codigo) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Não ouvi nada."
        SpeechRecognizer.ERROR_AUDIO -> "O microfone estava ocupado (erro 3)."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Sem internet para entender o comando (erro $codigo)."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "O reconhecimento estava ocupado (erro 8)."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Sem permissão de microfone (erro 9)."
        else -> "Erro no reconhecimento de voz (código $codigo)."
    }

    // ---------- 3) Respostas simples (a IA entra na Etapa 3) ----------

    private fun pensar(fala: String): String {
        val f = fala.lowercase(ptBR)
        val agora = Date()
        return when {
            f.isBlank() -> "Não entendi. Pode repetir?"
            "hora" in f -> "Agora são " + SimpleDateFormat("HH:mm", ptBR).format(agora) + "."
            "dia" in f || "data" in f ->
                "Hoje é " + SimpleDateFormat("EEEE, d 'de' MMMM", ptBR).format(agora) + "."
            "quem é você" in f || "seu nome" in f -> "Eu sou o JARVIS, seu assistente pessoal."
            "obrigad" in f -> "Às ordens."
            else -> "Ouvi: $fala. Na próxima etapa vou conseguir responder isso com inteligência artificial."
        }
    }

    private fun responder(texto: String) {
        aoMostrar(if (ultimaFala.isBlank()) "JARVIS: $texto" else "Você: $ultimaFala\nJARVIS: $texto")
        aoMudarEstado(EstadoJarvis.RESPONDENDO)
        falar(texto, ID_RESPOSTA)
    }

    // ---------- Voz ----------

    private fun falar(texto: String, tipo: String) {
        val id = tipo + (++contadorFalas)
        falaPendente = id
        if (!ttsPronto) {
            concluirFala(id)
            return
        }
        tts?.speak(texto, TextToSpeech.QUEUE_FLUSH, null, id)
        // Garantia: se o aviso de "terminei de falar" não chegar, segue mesmo assim
        main.postDelayed({ concluirFala(id) }, 2500L + texto.length * 90L)
    }

    private fun concluirFala(id: String?) {
        if (id == null || falaPendente != id) return
        falaPendente = null
        depoisDeFalar(id)
    }

    private fun depoisDeFalar(id: String) {
        if (pausado) return
        if (id.startsWith(ID_CHAMADA)) {
            // pequena pausa para o microfone ser liberado
            main.postDelayed({ ouvirComando() }, 400L)
        } else {
            ocupado = false
            ultimaFala = ""
            ouvirPalavra()
        }
    }

    private fun escolherVozMasculina() {
        val vozes = try { tts?.voices } catch (e: Exception) { null } ?: return
        val brasileiras = vozes.filter {
            it.locale.language == "pt" && it.locale.country == "BR" && !it.isNetworkConnectionRequired
        }
        val masculina = brasileiras.firstOrNull { it.name.contains("ptd") }
            ?: brasileiras.firstOrNull { it.name.contains("male", ignoreCase = true) && !it.name.contains("female", ignoreCase = true) }
        masculina?.let { tts?.voice = it }
    }

    companion object {
        private const val ID_CHAMADA = "chamada"
        private const val ID_RESPOSTA = "resposta"
    }
}
