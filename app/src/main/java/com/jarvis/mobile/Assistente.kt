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
import org.vosk.SpeakerModel
import org.vosk.android.StorageService
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.speech.RecognitionListener as OuvinteAndroid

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
    private val extras = Extras(context) { texto -> avisar(texto) }

    private var modelo: Model? = null
    private var vigia: Escuta? = null
    private var ultimaEscuta: Escuta? = null
    private var reconhecedor: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsPronto = false

    private var ocupado = false
    private var pausado = false
    private var ultimaFala = ""
    private var falaPendente: String? = null
    private var contadorFalas = 0
    private var contadorChamadas = 0

    // Ações no celular
    private var acaoDepois: (() -> Unit)? = null
    private var acaoConfirmar: (() -> Unit)? = null
    private var esperandoConfirmacao = false
    private var gravarDepois: ((File, Int) -> ResultadoAcao)? = null

    // Velocidade
    private var usarOffline = true
    private var inicioPedido = 0L
    private var esperaIA: Runnable? = null

    // Fone Bluetooth: microfone do fone só durante a conversa
    private var viaFone = false
    private var foco: AudioFocusRequest? = null

    // Conversa recente (para a IA lembrar do contexto)
    private val historico = mutableListOf<Pair<String, String>>()

    // Conversa contínua: depois de uma resposta, ouve mais 5 s sem precisar dizer "Jarvis" de novo
    private var continuarDepois = false
    private var emContinuacao = false
    private var rodadas = 0 // no máximo 3 perguntas seguidas sem "Jarvis" (evita conversar com a TV sem parar)
    private var ultimoTexto = ""

    // Registro de teste: saber se o JARVIS acordou pela voz e se alguém falou depois
    private var acordouPorVoz = false
    private var primeiraEscuta = false

    // Só a voz do Ricardo: modelo da "impressão da voz", perfil cadastrado e cadastro em andamento
    @Volatile private var modeloVoz: SpeakerModel? = null
    @Volatile private var perfilVoz: MinhaVoz.Perfil? = MinhaVoz.ler(prefs.getString("voz_perfil", null))
    @Volatile private var cadastro: MutableList<DoubleArray>? = null
    private var ultimaRecusa = 0L

    fun iniciar() {
        Registro.iniciar(context.filesDir)
        tts = TextToSpeech(context) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = ptBR
                aplicarVoz()
                ttsPronto = true
            }
        }
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { main.post { falaComecou(id) } }
            override fun onDone(id: String?) { main.post { concluirFala(id) } }
            override fun onError(id: String?) { main.post { erroNaFala(id) } }
            override fun onError(id: String?, errorCode: Int) { main.post { erroNaFala(id) } }
        })
        aquecerVoz()

        aoMudarEstado(EstadoJarvis.ESPERA)
        aoMostrar("Preparando a palavra \"Jarvis\"...")
        StorageService.unpack(context, "model-en-us", "model",
            { m ->
                // Modelo da "impressão da voz" (só a voz do Ricardo). Se falhar, segue sem ele.
                Thread {
                    val v = try {
                        SpeakerModel(StorageService.sync(context, "model-spk", "model-spk"))
                    } catch (e: Throwable) {
                        null
                    }
                    main.post {
                        modeloVoz = v
                        modelo = m
                        aoMostrar(
                            if (v == null && perfilVoz != null && vozLigada()) "Não consegui carregar o reconhecimento da sua voz: por enquanto atendo qualquer voz."
                            else ""
                        )
                        ouvirPalavra()
                    }
                }.start()
            },
            { e -> aoMostrar("Erro ao preparar o \"Jarvis\": ${e.message}") }
        )
        // Acompanha a corrida no Pista para avisar cada quilômetro
        extras.iniciar()
    }

    fun pronto(): Boolean = modelo != null && ttsPronto

    // Chamado ao tocar na barra, ao ouvir "Jarvis" ou pelo botão do fone
    fun acordar(viaFone: Boolean = false) {
        if (pausado) {
            aoMostrar("O JARVIS está pausado. Toque na barra para retomar.")
            return
        }
        // Durante a gravação de um áudio, tocar na barra (ou no fone) termina a gravação
        if (Gravador.finalizar()) return
        // Durante o cadastro da voz, tocar na barra cancela o cadastro
        if (cadastro != null) {
            cancelarCadastro()
            return
        }
        // Enquanto ele fala, tocar na barra (ou no fone) interrompe a fala
        if (ocupado) {
            interromper()
            return
        }
        ocupado = true
        primeiraEscuta = true
        acordouPorVoz = false
        rodadas = 0
        pararVigia()
        pegarFoco()
        aoMudarEstado(EstadoJarvis.RESPONDENDO)
        val saudacao = SAUDACOES[contadorChamadas++ % SAUDACOES.size]
        if (!viaFone) {
            falar(saudacao, ID_CHAMADA)
            return
        }
        this.viaFone = Fone.ligarMicrofone(context)
        aoMostrar(if (this.viaFone) "Ouvindo pelo fone..." else "Não consegui ligar o microfone do fone. Usando o do celular.")
        audioNoFone(this.viaFone)
        // espera o fone entrar no "modo de voz" antes de falar
        main.postDelayed({ falar(saudacao, ID_CHAMADA) }, if (this.viaFone) 1000L else 0L)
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
        continuarDepois = false
        emContinuacao = false
        cancelarEsperaIA()
        escutaAtual++
        desarmarSilencio()
        Gravador.cancelar()
        VozPremium.parar()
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
        extras.parar()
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
        val anterior = ultimaEscuta
        lateinit var esta: Escuta
        esta = Escuta(
            m,
            modeloVoz,
            aoOuvir = { json, volume -> verificar(json, volume, esta) },
            aoErro = { erro -> main.post { if (vigia === esta) aoMostrar("Erro no microfone: $erro") } }
        )
        vigia = esta
        ultimaEscuta = esta
        esta.iniciar(anterior)
        aoMudarEstado(EstadoJarvis.AGUARDANDO)
    }

    // Roda no fundo, a cada frase fechada pelo reconhecedor. A decisão fica em Regras.decidirJarvis
    // (testada automaticamente) e usa também o volume em volta do "Jarvis".
    private fun verificar(json: String?, volume: Regras.VolumeOuvido, esta: Escuta) {
        if (json == null) return
        val obj = try { JSONObject(json) } catch (e: Exception) { return }
        val lista = obj.optJSONArray("result") ?: return
        val palavras = (0 until lista.length()).mapNotNull { i ->
            val p = lista.optJSONObject(i) ?: return@mapNotNull null
            Regras.PalavraOuvida(p.optString("word"), p.optDouble("conf", 0.0), p.optDouble("start", 0.0), p.optDouble("end", 0.0))
        }
        val musica = context.getSystemService(AudioManager::class.java)?.isMusicActive == true
        val decisao = Regras.decidirJarvis(obj.optString("text"), palavras, musica, volume)
        val temJarvis = palavras.any { it.palavra == "jarvis" }
        // Impressão da voz desta frase (só vem com o modelo de voz carregado)
        val vetor = obj.optJSONArray("spk")?.let { a -> DoubleArray(a.length()) { a.optDouble(it, 0.0) } }
        val quadros = obj.optInt("spk_frames", 0)
        val linha = if (temJarvis) Registro.linhaJarvis(System.currentTimeMillis(), decisao.acordar, decisao.motivo, palavras, obj.optString("text"), musica) else ""

        // Cadastro da voz em andamento: junta as amostras em vez de acordar
        if (cadastro != null) {
            if (temJarvis) {
                Registro.anotar("$linha | cadastro da voz")
                main.post { if (vigia === esta) amostraVoz(decisao, vetor, quadros) }
            }
            return
        }

        val perfil = if (modeloVoz != null && vozLigada()) perfilVoz else null
        val conferencia = if (decisao.acordar) MinhaVoz.conferir(perfil, vetor, quadros) else null
        if (temJarvis) {
            val voz = conferencia?.let { c -> MinhaVoz.textoRegistro(c, perfil) + (if (c.aceita) "" else " | RECUSADO: ${c.motivo}") } ?: ""
            Registro.anotar(linha + voz)
        }
        if (conferencia != null && !conferencia.aceita) {
            main.post { if (vigia === esta) recusarVoz(conferencia) }
        } else if (decisao.acordar) {
            main.post {
                if (vigia === esta) {
                    acordar()
                    acordouPorVoz = true
                }
            }
        } else if (decisao.motivo != null) {
            // Mostra por que ignorou, para ajustar se ele estiver recusando o seu "Jarvis"
            main.post { if (vigia === esta && !ocupado) aoMostrar("Ouvi \"Jarvis\", mas ignorei (${decisao.motivo}).") }
        }
    }

    // ---------- Só a voz do Ricardo ----------

    fun vozLigada(): Boolean = prefs.getBoolean("voz_ligada", false)
    fun vozCadastrada(): Boolean = perfilVoz != null
    fun exigenciaVoz(): Float = (perfilVoz?.limite ?: 0.5).toFloat()

    fun ligarVoz(ligar: Boolean) {
        prefs.edit().putBoolean("voz_ligada", ligar && perfilVoz != null).apply()
    }

    fun ajustarExigencia(valor: Float) {
        val p = perfilVoz ?: return
        val novo = MinhaVoz.comLimite(p, valor.toDouble())
        perfilVoz = novo
        prefs.edit().putString("voz_perfil", MinhaVoz.salvar(novo)).apply()
    }

    fun apagarVoz() {
        cadastro = null
        perfilVoz = null
        prefs.edit().remove("voz_perfil").putBoolean("voz_ligada", false).apply()
        Registro.anotar(Registro.linhaEvento(System.currentTimeMillis(), "cadastro da voz apagado"))
    }

    // Começa o cadastro: o Ricardo diz "Jarvis" 8 vezes. Devolve o motivo se não der para começar.
    fun cadastrarVoz(): String? {
        if (modeloVoz == null) return "O reconhecimento de voz ainda não carregou. Tente de novo em alguns segundos."
        if (pausado) return "O JARVIS está pausado. Toque na barra para retomar."
        val lista = mutableListOf<DoubleArray>()
        cadastro = lista
        if (!ocupado) ouvirPalavra()
        aoMostrar("Cadastro da voz: diga \"Jarvis\" ${MinhaVoz.AMOSTRAS} vezes, com uma pausa de 2 segundos entre elas (0 de ${MinhaVoz.AMOSTRAS}). Toque na barra para cancelar.")
        // Se ficar pela metade, cancela sozinho depois de 2 minutos (senão o "Jarvis" não acordaria mais)
        main.postDelayed({
            if (cadastro === lista) {
                cadastro = null
                aoMostrar("Cadastro da voz cancelado: passou o tempo. Tente de novo pela tela Voz.")
            }
        }, 120_000L)
        return null
    }

    fun cancelarCadastro() {
        if (cadastro == null) return
        cadastro = null
        aoMostrar("Cadastro da voz cancelado.")
    }

    private fun amostraVoz(d: Regras.DecisaoJarvis, vetor: DoubleArray?, quadros: Int) {
        val lista = cadastro ?: return
        val valeu = d.acordar && vetor != null && vetor.isNotEmpty() && quadros >= MinhaVoz.QUADROS_MIN
        if (valeu) lista.add(vetor!!)
        val n = lista.size
        val total = MinhaVoz.AMOSTRAS
        if (n < total) {
            aoMostrar(
                if (valeu) "Cadastro da voz: $n de $total. Diga \"Jarvis\" de novo."
                else "Cadastro da voz: essa não valeu (${d.motivo ?: "não consegui ler a voz"}). Diga \"Jarvis\" de novo ($n de $total)."
            )
            return
        }
        cadastro = null
        val p = MinhaVoz.criarPerfil(lista)
        if (p == null) {
            aoMostrar("Não consegui montar o cadastro da voz. Tente de novo.")
            return
        }
        perfilVoz = p
        prefs.edit().putString("voz_perfil", MinhaVoz.salvar(p)).putBoolean("voz_ligada", true).apply()
        Registro.anotar(Registro.linhaEvento(System.currentTimeMillis(), String.format(ptBR, "voz cadastrada (exigência %.2f)", p.limite)))
        if (!avisar("Pronto, senhor. Sua voz está cadastrada. A partir de agora, só atendo o senhor.")) {
            aoMostrar("Voz cadastrada. A partir de agora, só atendo o senhor.")
        }
    }

    // Outra voz disse "Jarvis": recusa falando, no máximo uma vez a cada 30 s
    // (uma TV ou outra pessoa repetindo "Jarvis" não fica recebendo resposta sem parar)
    private fun recusarVoz(c: MinhaVoz.Conferencia) {
        val detalhe = c.motivo + (c.nota?.let { String.format(ptBR, ": voz %.2f, exigência %.2f", it, perfilVoz?.limite ?: 0.0) } ?: "")
        val agora = System.currentTimeMillis()
        if (!ocupado && agora - ultimaRecusa > 30_000L && avisar("Desculpe, não reconheci a voz. Só atendo o Ricardo.")) {
                        ultimaRecusa = agora
            aoMostrar("$ultimoTexto\n($detalhe)")
        } else if (!ocupado) {
            aoMostrar("Ouvi \"Jarvis\", mas não reconheci a voz ($detalhe).")
        }
    }

    // Solta o microfone no fundo, sem travar a tela (antes a tela esperava até 0,2 s)
    private fun pararVigia() {
        vigia?.parar()
        vigia = null
    }

    // ---------- 2) Ouvindo o comando (reconhecimento do Google, pt-BR) ----------

    // Cada escuta do comando tem um número: avisos atrasados de uma escuta antiga são ignorados
    private var escutaAtual = 0
    private var guardaSilencio: Runnable? = null

    private fun ouvirComando(continuacao: Boolean = false) {
        if (pausado) return
        emContinuacao = continuacao
        aoMudarEstado(EstadoJarvis.OUVINDO)
        val vez = ++escutaAtual
        val r = reconhecedor ?: criarReconhecedor().also { reconhecedor = it }
        r.setRecognitionListener(object : OuvinteAndroid {
            override fun onReadyForSpeech(params: Bundle?) {
                if (vez != escutaAtual) return
                // Na conversa contínua a resposta anterior continua na tela
                aoMostrar(if (emContinuacao) ultimoTexto + "\n\n🎙 Pode continuar falando..." else "Pode falar...")
                // Ninguém falou: volta a esperar o "Jarvis" logo, sem esperar o Google desistir
                armarSilencio(vez, if (emContinuacao) ESPERA_CONTINUACAO else Regras.esperaPorFalaMs(esperandoConfirmacao, viaFone))
            }
            override fun onBeginningOfSpeech() {
                // Começou a falar: o Google encerra sozinho quando a fala termina; isto é só a garantia
                if (vez == escutaAtual) armarSilencio(vez, 20_000L)
            }
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                if (vez != escutaAtual) return
                aoMudarEstado(EstadoJarvis.INTERPRETANDO)
                armarSilencio(vez, 10_000L)
            }
            override fun onError(error: Int) {
                if (vez != escutaAtual) return
                desarmarSilencio()
                // Sem o pacote offline de português: tenta de novo pela internet
                if (usarOffline && (error == 12 || error == 13)) {
                    usarOffline = false
                    reconhecedor?.destroy()
                    reconhecedor = null
                    ouvirComando(emContinuacao)
                    return
                }
                semComando(error)
            }
            override fun onResults(results: Bundle?) {
                if (vez != escutaAtual) return
                desarmarSilencio()
                val fala = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (primeiraEscuta && acordouPorVoz) Registro.anotar(Registro.linhaEvento(System.currentTimeMillis(), "comando: \"" + fala + "\""))
                primeiraEscuta = false
                acordouPorVoz = false
                emContinuacao = false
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
        // Se o reconhecimento nem chegar a ficar pronto, não deixa o JARVIS preso
        armarSilencio(vez, 8_000L)
        r.startListening(intent)
    }

    private fun armarSilencio(vez: Int, ms: Long) {
        guardaSilencio?.let { main.removeCallbacks(it) }
        val g = Runnable { if (vez == escutaAtual) silencio() }
        guardaSilencio = g
        main.postDelayed(g, ms)
    }

    private fun desarmarSilencio() {
        guardaSilencio?.let { main.removeCallbacks(it) }
        guardaSilencio = null
    }

    // Passou o tempo sem ninguém falar: encerra a escuta do comando na hora
    private fun silencio() {
        escutaAtual++ // qualquer aviso atrasado desta escuta passa a ser ignorado
        desarmarSilencio()
        try { reconhecedor?.cancel() } catch (e: Exception) {}
        semComando(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
    }

    // Não veio comando (silêncio ou erro): volta a esperar o "Jarvis"
    private fun semComando(erro: Int) {
        reconhecedor?.destroy()
        reconhecedor = null
        if (primeiraEscuta && acordouPorVoz) {
            Registro.anotar(Registro.linhaEvento(System.currentTimeMillis(), "acordou pela voz e ninguém falou depois (possível chamada falsa)"))
        }
        primeiraEscuta = false
        acordouPorVoz = false
        // Conversa contínua sem nova pergunta: encerra em silêncio, sem mensagem de erro
        if (emContinuacao) {
            emContinuacao = false
            ocupado = false
            soltarFone()
            soltarFoco()
            aoMostrar(ultimoTexto)
            ouvirPalavra()
            return
        }
        // Estava esperando o "sim": avisa em voz alta que cancelou (no fone você não vê a tela)
        if (esperandoConfirmacao) {
            esperandoConfirmacao = false
            acaoConfirmar = null
            responder("Não ouvi sua resposta, senhor. Cancelei.")
            return
        }
        aoMostrar(descreverErro(erro) + "\nDiga \"Jarvis\" de novo.")
        ocupado = false
        soltarFone()
        soltarFoco()
        ouvirPalavra()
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
        // "Cancela", "deixa pra lá", "obrigado": encerra na hora, sem passar pela IA
        when (Regras.desistencia(fala)) {
            Regras.Desistir.CANCELAR -> { responder("Certo, senhor."); return }
            Regras.Desistir.AGRADECER -> { responder("Às ordens, senhor."); return }
            Regras.Desistir.NAO -> {}
        }
        if (Regras.pedeAtualizar(fala)) {
            procurarAtualizacao()
            return
        }
        // "Jarvis, manda o registro": abre o compartilhar com o registro de teste do "Jarvis"
        if (Registro.pedeEnviar(fala)) {
            val texto = Registro.texto()
            if (texto.isBlank()) {
                responder("O registro ainda está vazio, senhor.")
            } else {
                acaoDepois = { compartilharRegistro(texto) }
                responder("Abrindo o registro para o senhor enviar.")
            }
            return
        }
        if (Registro.pedeApagar(fala)) {
            Registro.apagar()
            responder("Registro apagado, senhor.")
            return
        }
        // Recursos extras (Extras.kt): mensagens do WhatsApp
        if (extras.entende(fala)) {
            aoMudarEstado(EstadoJarvis.EXECUTANDO)
            extras.tratar(fala) { r -> if (!pausado) mostrarExtra(fala, r) }
            return
        }
        val local = comandoLocal(fala)
        if (local != null) {
            aoMudarEstado(EstadoJarvis.EXECUTANDO)
            responder(local, continuar = true)
            return
        }
        // Perguntas sobre a corrida em andamento no Pista
        if (Regras.ehPerguntaPista(fala)) {
            aoMudarEstado(EstadoJarvis.EXECUTANDO)
            aoMostrar("Você: $fala\nConsultando o Pista...")
            Pista.consultar(context) { dados ->
                if (!pausado) responder(Pista.resumo(dados), continuar = dados != null)
            }
            return
        }
        // Ações comuns entendidas no próprio celular, sem esperar a IA
        val rapida = Regras.acaoLocal(fala)
        if (rapida != null) {
            executarAcao(fala, rapida.acao, JSONObject(rapida.dados))
            return
        }
        perguntarIA(fala)
    }

    // "Jarvis, atualiza": procura versão nova no GitHub, baixa e abre a instalação
    private fun procurarAtualizacao() {
        aoMudarEstado(EstadoJarvis.EXECUTANDO)
        aoMostrar("Procurando atualização...")
        Atualizador.verificar(forcar = true) { v ->
            if (pausado) return@verificar
            val nova = v.novidade
            when {
                v.erro != null -> responder("Não consegui verificar as atualizações agora, senhor.")
                nova == null -> responder("O senhor já está com a versão mais recente.")
                else -> {
                    acaoDepois = { Atualizador.baixarEInstalar(context) { aoMostrar(it) } }
                    responder("Há uma versão nova, senhor. Vou baixar e abrir a instalação.")
                }
            }
        }
    }

    private fun perguntarIA(fala: String) {
        aoMudarEstado(EstadoJarvis.INTERPRETANDO)
        aoMostrar("Você: $fala\nPensando...")
        val pedido = historico.toList() + ("user" to fala)
        // Se a IA demorar, avisa em voz alta em vez de ficar mudo
        cancelarEsperaIA()
        val aviso = Runnable { if (!pausado) falar("Um momento, senhor.", ID_ESPERA) }
        esperaIA = aviso
        main.postDelayed(aviso, 2500L)
        IA.perguntar(pedido, vozPremium()?.let { VozPremium.nomeCompleto(it) }) { resultado ->
            cancelarEsperaIA()
            if (pausado) return@perguntar
            resultado
                .onSuccess { r ->
                    if (r.vozNaoConfigurada) VozPremium.indisponivel = true
                    val acao = r.acao
                    if (acao != null) {
                        executarAcao(fala, acao, r.dados)
                    } else {
                        guardar(fala, r.texto)
                        responder(r.texto, r.audio, continuar = true)
                    }
                }
                .onFailure { erro ->
                    responder("Desculpe, senhor, não consegui falar com a inteligência artificial: ${erro.message}")
                }
        }
    }

    private fun cancelarEsperaIA() {
        esperaIA?.let { main.removeCallbacks(it) }
        esperaIA = null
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

    private fun mostrarExtra(fala: String, r: ResultadoExtra) {
        guardar(fala, r.fala)
        if (r.confirmarAntes && r.executar != null) {
            apresentar(fala, ResultadoAcao(r.fala, r.executar, confirmarAntes = true))
        } else {
            acaoDepois = r.executar
            responder(r.fala, continuar = r.continuar && r.executar == null)
        }
    }

    // O JARVIS fala por conta própria (km da corrida, corrida salva), só se estiver livre.
    // Devolve false se estiver ocupado ou pausado: quem chamou tenta de novo depois.
    fun avisar(texto: String): Boolean {
        if (pausado || ocupado || modelo == null) return false
        ocupado = true
        rodadas = 0
        continuarDepois = false
        pararVigia()
        pegarFoco()
        aoMudarEstado(EstadoJarvis.RESPONDENDO)
        ultimoTexto = "JARVIS: $texto"
        aoMostrar(ultimoTexto)
        falar(texto, ID_AVISO)
        return true
    }

    // Tempo entre terminar de falar e a resposta ficar pronta
    private fun tempo(): String {
        if (inicioPedido == 0L) return ""
        val s = (System.currentTimeMillis() - inicioPedido) / 1000.0
        return String.format(ptBR, "\n⏱ %.1f s", s)
    }

    private fun guardar(fala: String, resposta: String) {
        historico.add("user" to fala)
        historico.add("assistant" to resposta)
        while (historico.size > 20) historico.removeAt(0)
    }

    // Resposta ao "Ligo para Fulano?": na dúvida, nunca envia (regras em Regras.confirmacao)
    private fun confirmar(fala: String) {
        esperandoConfirmacao = false
        val acao = acaoConfirmar
        acaoConfirmar = null
        when (Regras.confirmacao(fala)) {
            Regras.Resposta.SIM -> {
                acaoDepois = acao
                responder("Certo, senhor.")
            }
            Regras.Resposta.NAO -> responder("Como quiser, senhor. Cancelado.")
            Regras.Resposta.NAO_ENTENDI -> responder("Não entendi, senhor. Cancelei por segurança.")
        }
    }

    // Comandos resolvidos no próprio celular (rápidos e sem gastar crédito)
    private fun comandoLocal(fala: String): String? {
        val agora = Date()
        return when {
            fala.isBlank() -> "Não entendi, senhor. Pode repetir?"
            Regras.perguntaHora(fala) -> "São " + SimpleDateFormat("HH:mm", ptBR).format(agora) + ", senhor."
            Regras.perguntaData(fala) -> "Hoje é " + SimpleDateFormat("EEEE, d 'de' MMMM", ptBR).format(agora) + "."
            Regras.pedeVozDoCelular(fala) -> {
                prefs.edit().putString("voz_premium", "").apply()
                "Certo, voltei para a voz do celular."
            }
            Regras.pedeTrocarVoz(fala) -> proximaVoz()
                        Regras.pedeEsquecerConversa(fala) -> {
                historico.clear()
                "Pronto, senhor. Começamos uma conversa nova."
            }
            else -> null
        }
    }

    // continuar = depois de falar, ouve mais 5 s para uma nova pergunta sem "Jarvis"
    private fun responder(texto: String, audio: String? = null, continuar: Boolean = false) {
        continuarDepois = continuar
        ultimoTexto = (if (ultimaFala.isBlank()) "JARVIS: $texto" else "Você: $ultimaFala\nJARVIS: $texto") + tempo()
        aoMostrar(ultimoTexto)
        inicioPedido = 0L
        aoMudarEstado(EstadoJarvis.RESPONDENDO)
        falar(texto, ID_RESPOSTA, audio)
    }

    // ---------- Voz: premium (Google) quando disponível, senão a do celular ----------

    // Nome curto da voz premium escolhida, ou null para usar a voz do celular
    private fun vozPremium(): String? {
        if (premiumFora()) return null
        val v = prefs.getString("voz_premium", VozPremium.vozes.first()) ?: return null
        return v.takeIf { it in VozPremium.vozes }
    }

    // A voz premium (Google Cloud) não está ligada no servidor: lembra por 24 h, para não
    // tentar de novo a cada vez que o JARVIS liga (isso atrasava a primeira fala)
    private fun premiumFora(): Boolean {
        val agora = System.currentTimeMillis()
        if (VozPremium.indisponivel) {
            prefs.edit().putLong("premium_fora_desde", agora).apply()
            return true
        }
        val desde = prefs.getLong("premium_fora_desde", 0L)
        if (desde > 0L && agora - desde < 24 * 3_600_000L) {
            VozPremium.indisponivel = true
            return true
        }
        return false
    }

    private fun aquecerVoz() {
        val v = vozPremium() ?: return
        VozPremium.aquecer(context, v, FRASES_FIXAS)
    }

    private fun falar(texto: String, tipo: String, audio: String? = null) {
        val id = tipo + (++contadorFalas)
        falaPendente = id
        tts?.stop()
        val voz = vozPremium()
        if (voz != null) {
            VozPremium.falar(context, texto, voz, audio, viaFone) { ok ->
                if (falaPendente == id) {
                    if (ok) concluirFala(id) else falarNoCelular(texto, id)
                }
            }
            return
        }
        falarNoCelular(texto, id)
    }

    private fun falarNoCelular(texto: String, id: String) {
        if (!ttsPronto) {
            concluirFala(id)
            return
        }
        escolherVozDaFala(rapida = id.startsWith(ID_CHAMADA))
        tts?.speak(texto, TextToSpeech.QUEUE_FLUSH, null, id)
        // Garantia: se o aviso de "terminei de falar" não chegar, segue mesmo assim.
        // A conta é refeita quando a fala realmente começa (no fone ela demora a começar),
        // para nunca cortar uma resposta longa no meio.
        textoFalando = texto
        armarGuarda(id, Regras.duracaoFalaMs(texto, velocidade()) + (if (viaFone) 4000L else 2000L))
    }

    // ---------- Voz do celular mais natural ----------
    // As vozes "precisa de internet" do Google soam bem mais humanas que as offline. Para não ficar mudo
    // nem lento: o "Sim, senhor?" usa a versão offline da mesma voz (sai na hora) e, se a internet
    // falhar no meio de uma resposta, ela é repetida na versão offline.

    private var vozPreferida: android.speech.tts.Voice? = null
    private var tentouOffline: String? = null

    private fun gemea(v: android.speech.tts.Voice, offline: Boolean): android.speech.tts.Voice? {
        val nome = if (offline) v.name.replace("-network", "-local") else v.name.replace("-local", "-network")
        if (nome == v.name) return null
        return try { tts?.voices?.firstOrNull { it.name == nome } } catch (e: Exception) { null }
    }

    private fun escolherVozDaFala(rapida: Boolean) {
        val t = tts ?: return
        val preferida = vozPreferida ?: return
        val alvo = if (rapida && preferida.isNetworkConnectionRequired) gemea(preferida, true) ?: preferida else preferida
        try { if (t.voice?.name != alvo.name) t.voice = alvo } catch (e: Exception) {}
    }

    // A voz da internet falhou (sem rede ou rede lenta): repete a mesma frase na voz offline
    private fun erroNaFala(id: String?) {
        val t = tts
        val atual = try { t?.voice } catch (e: Exception) { null }
        if (t != null && id != null && falaPendente == id && tentouOffline != id && atual?.isNetworkConnectionRequired == true) {
            val offline = gemea(atual, true)
            if (offline != null) {
                tentouOffline = id
                t.voice = offline
                t.speak(textoFalando, TextToSpeech.QUEUE_FLUSH, null, id)
                armarGuarda(id, Regras.duracaoFalaMs(textoFalando, velocidade()) + 2000L)
                return
            }
        }
        concluirFala(id)
    }

    private var guardaFala: Runnable? = null
    private var textoFalando = ""

    private fun armarGuarda(id: String, ms: Long) {
        guardaFala?.let { main.removeCallbacks(it) }
        val r = Runnable { concluirFala(id) }
        guardaFala = r
        main.postDelayed(r, ms)
    }

    private fun falaComecou(id: String?) {
        if (id == null || falaPendente != id) return
        armarGuarda(id, Regras.duracaoFalaMs(textoFalando, velocidade()))
    }

    private fun concluirFala(id: String?) {
        if (id == null || falaPendente != id) return
        falaPendente = null
        guardaFala?.let { main.removeCallbacks(it) }
        guardaFala = null
        depoisDeFalar(id)
    }

    private fun depoisDeFalar(id: String) {
        if (pausado) return
        if (id.startsWith(ID_ESPERA)) {
            // "Um momento, senhor." -- continua esperando a IA
        } else if (id.startsWith(ID_GRAVA)) {
            main.postDelayed({ gravar() }, if (viaFone) 600L else 150L)
        } else if (id.startsWith(ID_CHAMADA) || id.startsWith(ID_CONFIRMA)) {
            // pequena pausa para o microfone ser liberado
            main.postDelayed({ ouvirComando() }, 150L)
        } else if (id.startsWith(ID_RESPOSTA) && continuarDepois && acaoDepois == null && rodadas < MAX_CONTINUACOES) {
            // Conversa contínua: ouve de novo sem precisar dizer "Jarvis"
            continuarDepois = false
            rodadas++
            main.postDelayed({ if (!pausado) ouvirComando(continuacao = true) }, if (viaFone) 600L else 150L)
        } else if (viaFone) {
            // No fone, o fim da fala ainda está a caminho: espera antes de desligar o microfone do fone
            main.postDelayed({ terminarConversa() }, 1500L)
        } else {
            terminarConversa()
        }
    }

    // Tocar na barra (ou no fone) enquanto ele fala: para a fala na hora
    private fun interromper() {
        val id = falaPendente ?: return // ouvindo ou pensando: não há fala para interromper
        if (id.startsWith(ID_ESPERA)) return // "Um momento, senhor": a resposta da IA ainda vem
        tts?.stop()
        VozPremium.parar()
        if (id.startsWith(ID_CHAMADA) || id.startsWith(ID_CONFIRMA) || id.startsWith(ID_GRAVA) ||
            id.startsWith(ID_TESTE) || id.startsWith(ID_AVISO) || acaoDepois != null
        ) {
            // Pula só a fala: segue para o que vinha depois (ouvir, gravar ou executar o que foi pedido)
            concluirFala(id)
            return
        }
        // Resposta comum: cala e ouve uma nova pergunta na hora
        falaPendente = null
        guardaFala?.let { main.removeCallbacks(it) }
        guardaFala = null
        continuarDepois = false
        aoMostrar(ultimoTexto)
        main.postDelayed({ if (!pausado) ouvirComando() }, 150L)
    }

    // Abre o "compartilhar" do Android com o registro de teste (WhatsApp, e-mail, Telegram...)
    private fun compartilharRegistro(texto: String) {
        try {
            val envio = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Registro do JARVIS")
                putExtra(Intent.EXTRA_TEXT, "Registro do JARVIS (versão ${BuildConfig.VERSION_NAME})\n\n" + texto)
            }
            context.startActivity(Intent.createChooser(envio, "Enviar o registro").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            aoMostrar("Não consegui abrir o compartilhar: ${e.message}")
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
        aoMostrar("Gravando o áudio... fique em silêncio ou toque na barra para terminar.")
        Gravador.iniciar(context, viaFone) { arquivo, segundos ->
            if (pausado) return@iniciar
            if (arquivo == null) responder("Não consegui gravar ou não ouvi nada, senhor. Cancelei o áudio.")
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

    // Vozes do celular (usadas na tela "Voz" e quando a voz premium não está disponível)
    fun vozes(): List<VozInfo> {
        val lista = try { tts?.voices?.toList() } catch (e: Exception) { null } ?: return emptyList()
        return lista
            .filter { it.locale.language == "pt" && it.locale.country == "BR" }
            .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.name }))
            .mapIndexed { i, v ->
                VozInfo(v.name, "Voz ${i + 1}" + if (v.isNetworkConnectionRequired) " · precisa de internet" else " · offline")
            }
    }

    // A voz escolhida (não a versão offline usada só no "Sim, senhor?")
    fun vozAtual(): String? = vozPreferida?.name ?: try { tts?.voice?.name } catch (e: Exception) { null }
    fun tom(): Float = prefs.getFloat("tom", 0.8f)
    fun velocidade(): Float = prefs.getFloat("velocidade", 0.95f)

    // Escolher uma voz na tela "Voz" passa a usar a voz do celular
    fun escolherVoz(nome: String) {
        prefs.edit().putString("voz", nome).putString("voz_premium", "").apply()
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
        falar("Olá, senhor Ricardo. Esta é a minha voz.", ID_TESTE)
    }

    // "Muda a voz": passa pelas vozes premium e, no fim, pela voz do celular
    private fun proximaVoz(): String {
        if (premiumFora()) return proximaVozDoCelular()
        val ordem = VozPremium.vozes + ""
        val atual = prefs.getString("voz_premium", VozPremium.vozes.first()) ?: ""
        val i = ordem.indexOf(atual).let { if (it < 0) 0 else it }
        val nova = ordem[(i + 1) % ordem.size]
        prefs.edit().putString("voz_premium", nova).apply()
        if (nova.isBlank()) return "Certo, esta é a voz do celular. Para voltar às vozes novas, diga: muda a voz."
        aquecerVoz()
        val n = VozPremium.vozes.indexOf(nova) + 1
        return "Pronto, senhor. Esta é a voz $n de ${VozPremium.vozes.size}. Gostou?"
    }

    private fun proximaVozDoCelular(): String {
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
        vozPreferida = try { t.voice } catch (e: Exception) { null }
        t.setPitch(tom())
        t.setSpeechRate(velocidade())
    }

    // Sem voz escolhida: voz masculina brasileira, de preferência a da internet (mais natural)
    private fun escolherVozMasculina() {
        val vozes = try { tts?.voices } catch (e: Exception) { null } ?: return
        val brasileiras = vozes.filter { it.locale.language == "pt" && it.locale.country == "BR" }
        fun masculina(v: android.speech.tts.Voice) = v.name.contains("ptd") ||
            (v.name.contains("male", ignoreCase = true) && !v.name.contains("female", ignoreCase = true))
        val escolhida = brasileiras.firstOrNull { masculina(it) && it.isNetworkConnectionRequired }
            ?: brasileiras.firstOrNull { masculina(it) }
        escolhida?.let { tts?.voice = it }
    }

    companion object {
        private const val ID_CHAMADA = "chamada"
        private const val ID_RESPOSTA = "resposta"
        private const val ID_TESTE = "teste"
        private const val ID_CONFIRMA = "confirma"
        private const val ID_GRAVA = "grava"
        private const val ID_ESPERA = "espera"
        private const val ID_AVISO = "aviso"

        // Conversa contínua: quanto tempo ouvir uma nova pergunta depois da resposta
        private const val ESPERA_CONTINUACAO = 5000L
        private const val MAX_CONTINUACOES = 3

        // "Sim, senhor?" na maioria das vezes, para responder rápido
        private val SAUDACOES = listOf("Sim, senhor?", "Sim, senhor?", "Pois não, senhor?")

        // Frases que ficam guardadas no celular para sair na hora com a voz premium
        private val FRASES_FIXAS = listOf(
            "Sim, senhor?", "Pois não, senhor?", "Certo, senhor.", "Um momento, senhor.",
            "Como quiser, senhor. Cancelado.", "Não entendi, senhor. Cancelei por segurança.",
            "Não ouvi sua resposta, senhor. Cancelei.", "Não entendi, senhor. Pode repetir?",
            "Pronto, abrindo a nota.", "Cronômetro iniciado.", "Pode deixar, vou lembrar disso.",
            "Às ordens, senhor.", "Abrindo o registro para o senhor enviar.", "Registro apagado, senhor."
        )
    }
}
