package com.jarvis.mobile

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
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
import java.io.File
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
    private var gravarDepois: ((File, Int) -> ResultadoAcao)? = null

    // Velocidade (Etapa 5)
    private var usarOffline = true
    private var inicioPedido = 0L

    // Fone Bluetooth (Etapa 5b): microfone do fone só durante a conversa
    private var viaFone = false
    private var foco: AudioFocusRequest? = null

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

    fun pronto(): Boolean = modelo != null && ttsPronto

    // Chamado ao tocar na barra, ao ouvir "Jarvis" ou pelo botão do fone
    fun acordar(viaFone: Boolean = false) {
        if (pausado) {
            aoMostrar("O JARVIS está pausado. Toque na barra para retomar.")
            return
        }
        if (Gravador.finalizar() || ocupado) return
        ocupado = true
        pararVigia()
        pegarFoco()
        aoMudarEstado(EstadoJarvis.RESPONDENDO)
        if (!viaFone) {
            falar("Sim?", ID_CHAMADA)
            return
        }
        this.viaFone = Fone.ligarMicrofone(context)
        aoMostrar(if (this.viaFone) "Ouvindo pelo fone..." else "Não consegui ligar o microfone do fone. Usando o do celular.")
        audioNoFone(this.viaFone)
        // espera o fone entrar no "modo de voz" antes de falar
        main.postDelayed({ falar("Sim?", ID_CHAMADA) }, if (this.viaFone) 1000L else 0L)
    }

    // Pausa a música durante toda a conversa e devolve no final
    private fun pegarFoco() {
        if (foco != null) return
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val pedido = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            )
            .setOnAudioFocusChangeListener { }
            .build()
        am.requestAudioFocus(pedido)
        foco = pedido
    }

    private fun soltarFoco() {
        val f = foco ?: return
        foco = null
        context.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(f)
    }

    // No modo de voz do fone, a fala precisa sair pelo canal de chamada (senão fica muda)
    private fun audioNoFone(ligado: Boolean) {
        val uso = if (ligado) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_ASSISTANT
        tts?.setAudioAttributes(
            AudioAttributes.Builder().setUsage(uso).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        )
    }

    fun pausar() {
        pausado = true
        ocupado = false
        falaPendente = null
        acaoDepois = null
        acaoConfirmar = null
        esperandoConfirmacao = false
        gravarDepois = null
        Gravador.cancelar()
        soltarFone()
        soltarFoco()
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

    // Aceita o "Jarvis" falado com pausa antes e depois (não no meio de uma fala corrida, como no TikTok)
    // e com confiança alta; mais exigente quando outro app está tocando som
    private fun verificar(json: String?) {
        if (json == null) return
        val obj = try { JSONObject(json) } catch (e: Exception) { return }
        val palavras = obj.optJSONArray("result") ?: return
        val audio = context.getSystemService(android.media.AudioManager::class.java)
        val minimo = if (audio?.isMusicActive == true) 0.98 else 0.93
        for (i in 0 until palavras.length()) {
            val p = palavras.optJSONObject(i) ?: continue
            if (p.optString("word") != "jarvis") continue
            val conf = p.optDouble("conf", 0.0)
            val antes = palavras.optJSONObject(i - 1)
            val depois = palavras.optJSONObject(i + 1)
            val pausaAntes = antes == null || p.optDouble("start") - antes.optDouble("end") >= 0.3
            val pausaDepois = depois == null || depois.optDouble("start") - p.optDouble("end") >= 0.3
            if (conf >= minimo && pausaAntes && pausaDepois) {
                main.post { acordar() }
                return
            }
            // Mostra por que ignorou, para ajustar se ele estiver recusando o seu "Jarvis"
            val motivo = if (conf < minimo) String.format(ptBR, "confiança %.2f", conf) else "sem pausa"
            main.post { if (!ocupado) aoMostrar("Ouvi \"Jarvis\", mas ignorei ($motivo).") }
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
                soltarFoco()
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
        apresentar(fala, res)
    }

    private fun apresentar(fala: String, res: ResultadoAcao) {
        aoMudarEstado(EstadoJarvis.EXECUTANDO)
        if (res.gravar != null) {
            // Áudio: fala as instruções e depois começa a gravar
            gravarDepois = res.gravar
            aoMostrar("Você: $fala\nJARVIS: ${res.fala}")
            inicioPedido = 0L
            falar(res.fala, ID_GRAVA)
        } else if (res.confirmarAntes && res.executar != null) {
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
            if (seg > 0) return "timer" to JSONObject().put("segundos", seg)
        }

        if (Regex("\\b(alarme|despertador|me acorda|me acorde)\\b").containsMatchIn(f)) {
            val t = numerosPorExtenso(f)
            // "daqui a 10 minutos" e outros casos complicados ficam com a IA
            if ("daqui" in t || "minuto" in t || "amanhã" in t) return null
            val m = Regex("(\\d{1,2})(?:\\s*(?::|h|horas?)\\s*(\\d{2})?)?").find(t) ?: return null
            var hora = m.groupValues[1].toInt()
            var minuto = m.groupValues[2].toIntOrNull() ?: 0
            if ("e meia" in t) minuto = 30
            if (hora < 12 && ("da tarde" in t || "da noite" in t)) hora += 12
            if (hora in 0..23 && minuto in 0..59) {
                return "alarme" to JSONObject().put("hora", hora).put("minuto", minuto)
            }
        }
        return null
    }

    private fun numerosPorExtenso(t: String): String {
        val mapa = mapOf(
            "um" to "1", "uma" to "1", "dois" to "2", "duas" to "2", "três" to "3", "tres" to "3",
            "quatro" to "4", "cinco" to "5", "seis" to "6", "sete" to "7", "oito" to "8",
            "nove" to "9", "dez" to "10", "onze" to "11", "doze" to "12", "quinze" to "15",
            "vinte" to "20", "trinta" to "30", "quarenta" to "40", "cinquenta" to "50"
        )
        return t.split(" ").joinToString(" ") { mapa[it] ?: it }
    }

    private fun guardar(fala: String, resposta: String) {
        historico.add("user" to fala)
        historico.add("assistant" to resposta)
        while (historico.size > 20) historico.removeAt(0)
    }

    // Resposta ao "Ligo para Fulano?"
    private fun confirmar(fala: String) {
        esperandoConfirmacao = false
        val f = " " + fala.lowercase(ptBR).replace(Regex("[^\\p{L}\\p{N} ]"), " ") + " "
        val sim = listOf(" sim ", " pode ", " liga ", " ligue ", " isso ", " confirma", " claro ", " manda ", " ok ")
            .any { it in f } && " não " !in f
        val acao = acaoConfirmar
        acaoConfirmar = null
        if (sim && acao != null) {
            acaoDepois = acao
            responder("Certo.")
        } else {
            responder("Tudo bem, cancelei.")
        }
    }

    // Comandos resolvidos no próprio celular (rápidos e sem gastar crédito)
    private fun comandoLocal(fala: String): String? {
        val f = fala.lowercase(ptBR)
        val agora = Date()
        return when {
            f.isBlank() -> "Não entendi. Pode repetir?"
            "que horas" in f || f.trim() == "hora" || "horas são" in f ->
                "Agora são " + SimpleDateFormat("HH:mm", ptBR).format(agora) + "."
            "que dia é hoje" in f || "qual a data" in f || "data de hoje" in f ->
                "Hoje é " + SimpleDateFormat("EEEE, d 'de' MMMM", ptBR).format(agora) + "."
            ("muda" in f || "mude" in f || "troca" in f || "troque" in f || "outra" in f || "próxima" in f) && "voz" in f ->
                proximaVoz()
            "esquece" in f && "conversa" in f -> {
                historico.clear()
                "Pronto, comecei uma conversa nova."
            }
            else -> null
        }
    }

    private fun responder(texto: String) {
        aoMostrar((if (ultimaFala.isBlank()) "JARVIS: $texto" else "Você: $ultimaFala\nJARVIS: $texto") + tempo())
        inicioPedido = 0L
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
        if (id.startsWith(ID_GRAVA)) {
            main.postDelayed({ gravar() }, if (viaFone) 600L else 150L)
        } else if (id.startsWith(ID_CHAMADA) || id.startsWith(ID_CONFIRMA)) {
            // pequena pausa para o microfone ser liberado
            main.postDelayed({ ouvirComando() }, 150L)
        } else if (viaFone) {
            // No fone, o fim da fala ainda está a caminho: espera antes de desligar o microfone do fone
            main.postDelayed({ terminarConversa() }, 1500L)
        } else {
            terminarConversa()
        }
    }

    // Grava o áudio do WhatsApp; para sozinho quando o Ricardo fica em silêncio
    private fun gravar() {
        val depois = gravarDepois
        gravarDepois = null
        if (depois == null || pausado) {
            terminarConversa()
            return
        }
        aoMudarEstado(EstadoJarvis.OUVINDO)
        aoMostrar("Gravando o áudio... fique em silêncio para terminar.")
        Gravador.iniciar(context, viaFone) { arquivo, segundos ->
            if (pausado) return@iniciar
            if (arquivo == null) responder("Não consegui gravar ou não ouvi nada. Cancelei o áudio.")
            else apresentar("(áudio gravado)", depois(arquivo, segundos))
        }
    }

    private fun terminarConversa() {
        if (pausado) return
        ocupado = false
        ultimaFala = ""
        soltarFone()
        soltarFoco()
        val acao = acaoDepois
        acaoDepois = null
        if (acao != null) acao()
        ouvirPalavra()
    }

    private fun soltarFone() {
        if (viaFone) {
            viaFone = false
            Fone.desligarMicrofone(context)
            audioNoFone(false)
        }
    }

    // ---------- Escolha de voz (tela "Voz" e comando "muda a voz") ----------

    fun vozes(): List<VozInfo> {
        val lista = try { tts?.voices?.toList() } catch (e: Exception) { null } ?: return emptyList()
        return lista
            .filter { it.locale.language == "pt" && it.locale.country == "BR" }
            .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.name }))
            .mapIndexed { i, v ->
                VozInfo(v.name, "Voz ${i + 1}" + if (v.isNetworkConnectionRequired) " · precisa de internet" else " · offline")
            }
    }

    fun vozAtual(): String? = try { tts?.voice?.name } catch (e: Exception) { null }
    fun tom(): Float = prefs.getFloat("tom", 0.8f)
    fun velocidade(): Float = prefs.getFloat("velocidade", 0.95f)

    fun escolherVoz(nome: String) {
        prefs.edit().putString("voz", nome).apply()
        aplicarVoz()
        testarVoz()
    }

    fun ajustar(tom: Float, velocidade: Float) {
        prefs.edit().putFloat("tom", tom).putFloat("velocidade", velocidade).apply()
        aplicarVoz()
    }

    fun testarVoz() {
        if (ocupado || pausado || !ttsPronto) return
        ocupado = true
        pararVigia()
        pegarFoco()
        aoMudarEstado(EstadoJarvis.RESPONDENDO)
        falar("Olá, Ricardo. Esta é a minha voz.", ID_TESTE)
    }

    private fun proximaVoz(): String {
        val lista = vozes()
        if (lista.size < 2) return "Não encontrei outras vozes em português neste celular."
        val atual = lista.indexOfFirst { it.nome == vozAtual() }
        val nova = lista[(atual + 1) % lista.size]
        prefs.edit().putString("voz", nova.nome).apply()
        aplicarVoz()
        return "Pronto, mudei para a " + nova.rotulo.substringBefore(" ·").lowercase(ptBR) + ". Gostou?"
    }

    private fun aplicarVoz() {
        val t = tts ?: return
        val salva = prefs.getString("voz", null)
        val voz = try { t.voices?.firstOrNull { it.name == salva } } catch (e: Exception) { null }
        if (voz != null) t.voice = voz else escolherVozMasculina()
        t.setPitch(tom())
        t.setSpeechRate(velocidade())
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
        private const val ID_TESTE = "teste"
        private const val ID_CONFIRMA = "confirma"
        private const val ID_GRAVA = "grava"
    }
}
