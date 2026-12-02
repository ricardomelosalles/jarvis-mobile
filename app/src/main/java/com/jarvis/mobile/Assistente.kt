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

data class VozInfo(val nome: String, val rotulo: String)

class Assistente(
    private val context: Context,
    private val aoMudarEstado: (EstadoJarvis) -> Unit,
    private val aoMostrar: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val ptBR = Locale("pt", "BR")
    private val prefs = context.getSharedPreferences("jarvis", Context.MODE_PRIVATE)
    private val acoes = Acoes(context)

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

    // Ações no celular (Etapa 4)
    private var acaoDepois: (() -> Unit)? = null
    private var acaoConfirmar: (() -> Unit)? = null
    private var esperandoConfirmacao = false

    // Velocidade (Etapa 5)
    private var usarOffline = true
    private var inicioPedido = 0L

    // Fone Bluetooth (Etapa 5b): microfone do fone só durante a conversa
    private var viaFone = false

    // Conversa recente (para a IA lembrar do contexto)
    private val historico = mutableListOf<Pair<String, String>>()

    fun iniciar() {
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = ptBR
                aplicarVoz()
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

    // Chamado ao tocar na barra, ao ouvir "Jarvis" ou pelo botão do fone
    fun acordar(viaFone: Boolean = false) {
        if (ocupado || pausado) return
        ocupado = true
        pararVigia()
        if (viaFone) this.viaFone = Fone.ligarMicrofone(context)
        aoMudarEstado(EstadoJarvis.RESPONDENDO)
        falar("Sim?", ID_CHAMADA)
    }

    fun pausar() {
        pausado = true
        ocupado = false
        falaPendente = null
        acaoDepois = null
        acaoConfirmar = null
        esperandoConfirmacao = false
        soltarFone()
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
            rec.setWords(true)
            vigia = SpeechService(rec, 16000f).also { it.startListening(ouvinteVosk) }
            aoMudarEstado(EstadoJarvis.AGUARDANDO)
        } catch (e: Exception) {
            aoMostrar("Erro no microfone: ${e.message}")
        }
    }

    private val ouvinteVosk = object : OuvinteVosk {
        // Só o resultado final conta: o parcial disparava com sons parecidos (TikTok, TV, música)
        override fun onPartialResult(hipotese: String?) {}
        override fun onResult(hipotese: String?) { verificar(hipotese) }
        override fun onFinalResult(hipotese: String?) { verificar(hipotese) }
        override fun onError(e: Exception?) { aoMostrar("Erro: ${e?.message}") }
        override fun onTimeout() {}
    }

    // Aceita o "Jarvis" só com confiança alta; mais exigente quando outro app está tocando som
    private fun verificar(json: String?) {
        if (json == null) return
        val obj = try { JSONObject(json) } catch (e: Exception) { return }
        // "Jarvis" tem que vir sozinho (seguido de pausa), não no meio de uma fala corrida
        val falado = obj.optString("text").split(" ").filter { it.isNotBlank() }
        if (falado.isEmpty() || falado.size > 2) return
        val palavras = obj.optJSONArray("result") ?: return
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        val minimo = if (audio?.isMusicActive == true) 0.98 else 0.93
        for (i in 0 until palavras.length()) {
            val p = palavras.optJSONObject(i) ?: continue
            if (p.optString("word") == "jarvis" && p.optDouble("conf", 0.0) >= minimo) {
                main.post { acordar() }
                return
            }
        }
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
                // Sem o pacote offline de português: tenta de novo pela internet
                if (usarOffline && (error == 12 || error == 13)) {
                    usarOffline = false
                    reconhecedor?.destroy()
                    reconhecedor = null
                    ouvirComando()
                    return
                }
                if (esperandoConfirmacao) {
                    esperandoConfirmacao = false
                    acaoConfirmar = null
                }
                aoMostrar(descreverErro(error) + "\nDiga \"Jarvis\" de novo.")
                reconhecedor?.destroy()
                reconhecedor = null
                ocupado = false
                soltarFone()
                ouvirPalavra()
            }
            override fun onResults(results: Bundle?) {
                val fala = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                ultimaFala = fala
                inicioPedido = System.currentTimeMillis()
                tratarFala(fala)
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, usarOffline)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 800L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 800L)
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

    // ---------- 3) Entender: primeiro no celular, depois na IA ----------

    private fun tratarFala(fala: String) {
        if (esperandoConfirmacao) {
            confirmar(fala)
            return
        }
        val local = comandoLocal(fala)
        if (local != null) {
            aoMudarEstado(EstadoJarvis.EXECUTANDO)
            responder(local)
            return
        }
        // Perguntas sobre a corrida em andamento no Pista
        if (Pista.ehPergunta(fala)) {
            aoMudarEstado(EstadoJarvis.EXECUTANDO)
            aoMostrar("Você: $fala\nConsultando o Pista...")
            Pista.consultar(context) { dados ->
                if (!pausado) responder(Pista.resumo(dados, fala))
            }
            return
        }
        // Ações comuns entendidas no próprio celular, sem esperar a IA
        val rapida = acaoLocal(fala)
        if (rapida != null) {
            executarAcao(fala, rapida.first, rapida.second)
            return
        }
        aoMudarEstado(EstadoJarvis.INTERPRETANDO)
        aoMostrar("Você: $fala\nPensando...")
        val pedido = historico.toList() + ("user" to fala)
        IA.perguntar(pedido) { resultado ->
            if (pausado) return@perguntar
            resultado
                .onSuccess { r ->
                    val acao = r.acao
                    if (acao != null) {
                        executarAcao(fala, acao, r.dados)
                    } else {
                        guardar(fala, r.texto)
                        responder(r.texto)
                    }
                }
                .onFailure { erro ->
                    responder("Não consegui falar com a inteligência artificial: ${erro.message}")
                }
        }
    }

    private fun executarAcao(fala: String, acao: String, dados: JSONObject) {
        val res = acoes.executar(acao, dados)
        guardar(fala, res.fala)
        aoMudarEstado(EstadoJarvis.EXECUTANDO)
        if (res.confirmarAntes && res.executar != null) {
            acaoConfirmar = res.executar
            esperandoConfirmacao = true
            aoMostrar("Você: $fala\nJARVIS: ${res.fala}" + tempo())
            inicioPedido = 0L
            falar(res.fala, ID_CONFIRMA)
        } else {
            acaoDepois = res.executar
            responder(res.fala)
        }
    }

    // Tempo entre terminar de falar e a resposta ficar pronta
    private fun tempo(): String {
        if (inicioPedido == 0L) return ""
        val s = (System.currentTimeMillis() - inicioPedido) / 1000.0
        return String.format(ptBR, "\n⏱ %.1f s", s)
    }

    // Entende "abre o X", "liga para X", "timer de X" e "alarme às X" sem a IA
    private fun acaoLocal(fala: String): Pair<String, JSONObject>? {
        val f = fala.lowercase(ptBR).trim().trimEnd('.', '!', '?')

        Regex("^(?:abre|abra|abrir|abri)\\s+(?:(?:o|a|os|as)\\s+)?(?:(?:app|aplicativo)\\s+)?(?:do\\s+|da\\s+)?(.+)$")
            .find(f)?.takeIf { it.groupValues[1].split(" ").size <= 3 }
            ?.let { return "abrir_app" to JSONObject().put("nome", it.groupValues[1]) }

        Regex("^(?:liga|ligue|ligar|telefona|telefone)\\s+(?:para|pra|pro)\\s+(?:(?:o|a)\\s+)?(.+)$")
            .find(f)?.takeIf { it.groupValues[1].split(" ").size <= 4 }
            ?.let { return "ligar" to JSONObject().put("contato", it.groupValues[1]) }

        if (Regex("\\b(timer|temporizador)\\b").containsMatchIn(f)) {
            val t = numerosPorExtenso(f)
            var seg = 0
            Regex("(\\d+)\\s*hora").find(t)?.let { seg += it.groupValues[1].toInt() * 3600 }
            Regex("(\\d+)\\s*min").find(t)?.let { seg += it.groupValues[1].toInt() * 60 }
            Regex("(\\d+)\\s*seg").find(t)?.let { seg += it.groupValues[1].toInt() }
            if ("meia hora" in t) seg += 1800
            if (seg > 0) return "timer" to JSONO
