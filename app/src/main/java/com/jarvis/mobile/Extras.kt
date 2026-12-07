package com.jarvis.mobile

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.KeyEvent
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.TimeZone

// O que o JARVIS responde e faz depois de um recurso extra
data class ResultadoExtra(
    val fala: String,
    val continuar: Boolean = false,          // ouve mais 5 s sem "Jarvis" depois de falar
    val executar: (() -> Unit)? = null,      // roda depois da fala (ou depois do "sim", se confirmarAntes)
    val confirmarAntes: Boolean = false
)

// Recursos novos ficam aqui, para não mexer no Assistente a cada etapa.
// Hoje: mensagens do WhatsApp (ler e responder), a corrida no Pista (comandos e aviso de cada km),
// a música, a previsão do tempo e a agenda.
// avisar = o JARVIS fala sozinho, sem ninguém chamar (devolve false se estiver ocupado)
class Extras(private val context: Context, private val avisar: (String) -> Boolean) {

    private val main = Handler(Looper.getMainLooper())
    private val caixa get() = LeitorNotificacoes.caixa
    private var pedido: Mensagens.Pedido? = null
    private var corrida: Corrida.Acao? = null
    private var musica: Musica.Pedido? = null
    private var tempo: Tempo.Pedido? = null
    private var agenda: Agenda.Pedido? = null
    private var ofertaLeituraAte = 0L // depois de "Quer que eu leia?", um "sim" lê as mensagens

    // Este pedido é para os extras? (chamado antes de tratar)
    fun entende(fala: String): Boolean {
        val oferta = System.currentTimeMillis() < ofertaLeituraAte
        ofertaLeituraAte = 0L
        pedido = null
        corrida = Corrida.entender(fala)
        if (corrida != null) return true
        musica = Musica.entender(fala)
        if (musica != null) return true
        tempo = Tempo.entender(fala)
        if (tempo != null) return true
        agenda = Agenda.entender(fala)
        if (agenda != null) return true
        if (oferta && Regras.confirmacao(fala) == Regras.Resposta.SIM && Mensagens.entender(fala) == null) {
            pedido = Mensagens.Pedido.Ler(null)
            return true
        }
        pedido = Mensagens.entender(fala) { caixa.acharConversa(it) != null }
        return pedido != null
    }

    fun tratar(fala: String, pronto: (ResultadoExtra) -> Unit) {
        corrida?.let { a ->
            corrida = null
            comandoCorrida(a, pronto)
            return
        }
        musica?.let { m ->
            musica = null
            pronto(controlarMusica(m))
            return
        }
        tempo?.let { t ->
            tempo = null
            previsao(t, pronto)
            return
        }
        agenda?.let { a ->
            agenda = null
            pronto(consultarAgenda(a))
            return
        }
        val p = pedido ?: return
        pedido = null
        pronto(mensagens(p))
    }

    // ---------- Corrida no Pista ----------

    private val monitor = Corrida.Monitor()
    private var acompanhando = false
    private var avisoPendente: Pair<String, Long>? = null // km para falar quando o JARVIS ficar livre

    // Pergunta ao Pista a cada 10 s durante a corrida (30 s sem corrida) e avisa cada quilômetro
    fun iniciar() {
        if (acompanhando) return
        acompanhando = true
        main.post(vigiarCorrida)
    }

    fun parar() {
        acompanhando = false
        main.removeCallbacks(vigiarCorrida)
    }

    private val vigiarCorrida: Runnable = object : Runnable {
        override fun run() {
            if (!acompanhando) return
            Pista.consultar(context) { d ->
                if (!acompanhando) return@consultar
                val aviso = monitor.ler(
                    d?.optString("estado")?.takeIf { it.isNotBlank() },
                    d?.optInt("km", 0) ?: 0,
                    d?.optDouble("kmTempo", 0.0) ?: 0.0,
                    d?.optDouble("ultimoKm", 0.0) ?: 0.0,
                    d?.optBoolean("voz", true) ?: true
                )
                if (aviso != null) avisoPendente = aviso to System.currentTimeMillis()
                falarAvisoPendente()
                main.postDelayed(this, if (monitor.acompanhando) 10_000L else 30_000L)
            }
        }
    }

    // Se o JARVIS estiver conversando, guarda o aviso e tenta de novo (até 1 minuto depois)
    private fun falarAvisoPendente() {
        val (texto, quando) = avisoPendente ?: return
        if (System.currentTimeMillis() - quando > 60_000L) {
            avisoPendente = null
            return
        }
        if (avisar(texto)) avisoPendente = null
        else main.postDelayed({ falarAvisoPendente() }, 3000L)
    }

    private fun comandoCorrida(acao: Corrida.Acao, pronto: (ResultadoExtra) -> Unit) {
        when (acao) {
            Corrida.Acao.INICIAR -> iniciarCorrida(pronto)
            Corrida.Acao.PAUSAR -> Pista.comando(context, "pausar") { r -> pronto(respostaCorrida(acao, r)) }
            Corrida.Acao.CONTINUAR -> Pista.comando(context, "continuar") { r -> pronto(respostaCorrida(acao, r)) }
            Corrida.Acao.ENCERRAR -> Pista.consultar(context) { d -> pronto(encerrarCorrida(d)) }
        }
    }

    private fun respostaCorrida(acao: Corrida.Acao, r: JSONObject?): ResultadoExtra =
        ResultadoExtra(Corrida.resposta(acao, r?.optString("resultado")?.takeIf { it.isNotBlank() }, r?.optString("estado")))

    // O GPS só pode começar com o Pista na tela: abre o Pista e manda o comando (até 4 tentativas,
    // porque o Pista pode estar carregando)
    private fun iniciarCorrida(pronto: (ResultadoExtra) -> Unit) {
        if (!Pista.abrir(context)) {
            pronto(ResultadoExtra("Não encontrei o app Pista neste celular, senhor."))
            return
        }
        fun tentar(vez: Int) {
            Pista.comando(context, "iniciar") { r ->
                val resultado = r?.optString("resultado")?.takeIf { it.isNotBlank() }
                when {
                    resultado == null && vez < 4 -> main.postDelayed({ tentar(vez + 1) }, 2000L)
                    resultado == null -> Pista.consultar(context) { d ->
                        // O Pista responde à consulta, mas não ao comando: é a versão antiga
                        pronto(ResultadoExtra(if (d != null) Corrida.PRECISA_ATUALIZAR else Corrida.resposta(Corrida.Acao.INICIAR, null, null)))
                    }
                    else -> {
                        if (resultado == "iniciando") {
                            monitor.comecou()
                            conferirInicio()
                        }
                        pronto(respostaCorrida(Corrida.Acao.INICIAR, r))
                    }
                }
            }
        }
        main.postDelayed({ tentar(1) }, 1500L)
    }

    // Se a corrida não começou (o Pista pediu uma permissão na tela ou o celular estava bloqueado), avisa
    private fun conferirInicio() {
        main.postDelayed({
            Pista.consultar(context) { d ->
                if (d != null && d.optString("estado") == "idle") {
                    avisar("A corrida ainda não começou, senhor. Confira a tela do Pista.")
                }
            }
        }, 8000L)
    }

    private fun encerrarCorrida(d: JSONObject?): ResultadoExtra {
        val estado = d?.optString("estado")
        if (d == null) return ResultadoExtra(Corrida.resposta(Corrida.Acao.ENCERRAR, null, null))
        if (estado != "running" && estado != "paused") return ResultadoExtra(Corrida.resposta(Corrida.Acao.ENCERRAR, "nada", estado))
        val metros = d.optDouble("metros", 0.0)
        if (metros < 100) return ResultadoExtra(Corrida.resposta(Corrida.Acao.ENCERRAR, "curta", estado))
        return ResultadoExtra(
            Corrida.perguntaEncerrar(metros, d.optDouble("segundos", 0.0)),
            confirmarAntes = true,
            executar = {
                Pista.comando(context, "salvar") { r ->
                    avisar(Corrida.resposta(Corrida.Acao.ENCERRAR, r?.optString("resultado")?.takeIf { it.isNotBlank() }, r?.optString("estado")))
                }
            }
        )
    }

    // ---------- Música (o app que estiver tocando) ----------

    private val audio get() = context.getSystemService(AudioManager::class.java)

    // Aperta o botão de mídia, como o botão do fone
    private fun tecla(codigo: Int) {
        val am = audio ?: return
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, codigo))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, codigo))
    }

    // Durante a conversa a música já fica pausada pelo JARVIS; tocar, pular e voltar
    // acontecem quando ele termina de falar (senão a música toca por cima da resposta)
    private fun controlarMusica(p: Musica.Pedido): ResultadoExtra = when (p) {
        is Musica.Pedido.Pausar -> {
            tecla(KeyEvent.KEYCODE_MEDIA_PAUSE)
            // Garantia: se o app voltar a tocar quando o JARVIS solta o som, pausa de novo
            ResultadoExtra(Musica.resposta(p), executar = {
                main.postDelayed({ if (audio?.isMusicActive == true) tecla(KeyEvent.KEYCODE_MEDIA_PAUSE) }, 800L)
            })
        }
        is Musica.Pedido.Tocar -> ResultadoExtra(Musica.resposta(p), executar = {
            main.postDelayed({ if (audio?.isMusicActive != true) tecla(KeyEvent.KEYCODE_MEDIA_PLAY) }, 600L)
        })
        is Musica.Pedido.Proxima -> ResultadoExtra(Musica.resposta(p), executar = { tecla(KeyEvent.KEYCODE_MEDIA_NEXT) })
        is Musica.Pedido.Anterior -> ResultadoExtra(Musica.resposta(p), executar = { tecla(KeyEvent.KEYCODE_MEDIA_PREVIOUS) })
        is Musica.Pedido.Aumentar, is Musica.Pedido.Diminuir, is Musica.Pedido.Volume -> {
            val am = audio
            if (am == null) ResultadoExtra("Não consegui mudar o volume, senhor.")
            else {
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val atual = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val novo = when (p) {
                    is Musica.Pedido.Aumentar -> Musica.passo(atual, max, true)
                    is Musica.Pedido.Diminuir -> Musica.passo(atual, max, false)
                    is Musica.Pedido.Volume -> Musica.nivel(p.porcento, max)
                    else -> atual
                }
                try {
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, novo, AudioManager.FLAG_SHOW_UI)
                    ResultadoExtra(Musica.resposta(p, Musica.porcento(am.getStreamVolume(AudioManager.STREAM_MUSIC), max)))
                } catch (e: Exception) {
                    ResultadoExtra("O celular não deixou mudar o volume, senhor.")
                }
            }
        }
        is Musica.Pedido.TocarNoApp -> tocarNoApp(p.app)
        is Musica.Pedido.Buscar -> ResultadoExtra(Musica.resposta(p), executar = {
            // Pede ao app de música do celular (YouTube Music, Spotify...) para procurar e tocar
            val busca = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                .putExtra(SearchManager.QUERY, p.oQue)
                .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(busca)
            } catch (e: Exception) {
                avisar("Não encontrei um app de música que aceite busca por voz, senhor.")
            }
        })
    }

    // Abre o app de música pelo nome (ex.: XPlayer) e dá play. Se não começar a tocar, tenta mais uma vez.
    private fun tocarNoApp(nome: String): ResultadoExtra {
        val pm = context.packageManager
        val alvo = Regras.normalizar(nome).replace(" ", "")
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val achado = apps.map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .map { (rotulo, pacote) -> Triple(rotulo, pacote, Regras.normalizar(rotulo).replace(" ", "")) }
            .sortedBy { (_, _, r) -> if (r == alvo) 0 else if (r.startsWith(alvo)) 1 else if (r.contains(alvo)) 2 else 3 }
            .firstOrNull { (_, _, r) -> r.contains(alvo) || (alvo.contains(r) && r.length >= 4) }
            ?: return ResultadoExtra("Não encontrei o app $nome neste celular, senhor.")
        val abrir = pm.getLaunchIntentForPackage(achado.second)
            ?: return ResultadoExtra("Não consegui abrir o ${achado.first}, senhor.")
        return ResultadoExtra("Abrindo o ${achado.first} e tocando.", executar = {
            try {
                context.startActivity(abrir.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                avisar("Não consegui abrir o ${achado.first}, senhor.")
                return@ResultadoExtra
            }
            main.postDelayed({
                if (audio?.isMusicActive != true) tecla(KeyEvent.KEYCODE_MEDIA_PLAY)
                main.postDelayed({
                    if (audio?.isMusicActive != true) tecla(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                }, 2500L)
            }, 2500L)
        })
    }

    // ---------- Previsão do tempo (Open-Meteo, sem chave) ----------

    private fun previsao(p: Tempo.Pedido, pronto: (ResultadoExtra) -> Unit) {
        Thread {
            val texto = try {
                var lat = Tempo.LAT_PADRAO
                var lon = Tempo.LON_PADRAO
                var lugar = Tempo.CIDADE_PADRAO
                var achou = true
                if (p.cidade != null) {
                    val r = JSONObject(baixar(Tempo.urlCidade(p.cidade))).optJSONArray("results")
                    val lista = (0 until (r?.length() ?: 0)).mapNotNull { r?.optJSONObject(it) }
                    // Prefere a cidade do Brasil ("Natal" também existe em outros países)
                    val c = lista.firstOrNull { it.optString("country_code") == "BR" } ?: lista.firstOrNull()
                    if (c == null) achou = false
                    else {
                        lat = c.optDouble("latitude", lat)
                        lon = c.optDouble("longitude", lon)
                        lugar = c.optString("name", p.cidade)
                    }
                }
                if (!achou) "Não encontrei a cidade ${p.cidade}, senhor."
                else {
                    val j = JSONObject(baixar(Tempo.urlPrevisao(lat, lon)))
                    val agora = j.optJSONObject("current")
                    val d = j.optJSONObject("daily") ?: throw IllegalStateException("sem previsão")
                    Tempo.frase(p, Tempo.Previsao(
                        lugar,
                        agora?.optDouble("temperature_2m", Double.NaN)?.takeIf { !it.isNaN() },
                        agora?.optInt("weather_code", -1)?.takeIf { it >= 0 },
                        numeros(d, "temperature_2m_max"),
                        numeros(d, "temperature_2m_min"),
                        numeros(d, "precipitation_probability_max").map { if (it.isNaN()) -1 else Math.round(it).toInt() },
                        numeros(d, "weather_code").map { if (it.isNaN()) -1 else it.toInt() }
                    ))
                }
            } catch (e: Exception) {
                "Não consegui ver a previsão do tempo agora, senhor. Confira a internet."
            }
            main.post { pronto(ResultadoExtra(texto, continuar = true)) }
        }.start()
    }

    private fun baixar(endereco: String): String {
        val con = URL(endereco).openConnection() as HttpURLConnection
        con.connectTimeout = 8000
        con.readTimeout = 8000
        try {
            if (con.responseCode != 200) throw IllegalStateException("HTTP ${con.responseCode}")
            return con.inputStream.bufferedReader().use { it.readText() }
        } finally {
            con.disconnect()
        }
    }

    private fun numeros(d: JSONObject, campo: String): List<Double> {
        val a = d.optJSONArray(campo) ?: return emptyList()
        return (0 until a.length()).map { a.optDouble(it, Double.NaN) }
    }

    // ---------- Agenda do celular ----------

    private fun consultarAgenda(p: Agenda.Pedido): ResultadoExtra {
        if (!Calendario.podeLer(context)) {
            return ResultadoExtra(
                "Para ler sua agenda, preciso da permissão de Agenda. Vou abrir as configurações do JARVIS: toque em Permissões, depois em Agenda, e permita.",
                executar = { Calendario.abrirPermissoes(context) }
            )
        }
        val agora = System.currentTimeMillis()
        val fuso = TimeZone.getDefault()
        val (de, ate) = Agenda.janela(p, agora, fuso)
        return try {
            ResultadoExtra(Agenda.frase(p, Calendario.eventos(context, de, ate), agora, fuso), continuar = true)
        } catch (e: Exception) {
            ResultadoExtra("Não consegui ler a agenda agora, senhor.")
        }
    }

    // ---------- WhatsApp ----------

    private fun mensagens(p: Mensagens.Pedido): ResultadoExtra {
        if (!LeitorNotificacoes.liberado(context)) {
            return ResultadoExtra(
                "Para ler o WhatsApp, preciso do acesso às notificações. Vou abrir a configuração: ative o JARVIS.",
                executar = { LeitorNotificacoes.abrirConfiguracao(context) }
            )
        }
        return when (p) {
            is Mensagens.Pedido.Contar -> {
                val novas = caixa.novas()
                if (novas.isNotEmpty()) ofertaLeituraAte = System.currentTimeMillis() + 20_000L
                ResultadoExtra(Mensagens.resumo(novas), continuar = novas.isNotEmpty())
            }
            is Mensagens.Pedido.Ler -> ler(p.nome)
            is Mensagens.Pedido.Responder -> responder(p.nome, p.texto)
        }
    }

    private fun ler(nome: String?): ResultadoExtra {
        val msgs = if (nome == null) {
            caixa.novas()
        } else {
            val c = caixa.acharConversa(nome)
                ?: return ResultadoExtra("Não tenho mensagens novas de $nome, senhor.")
            caixa.daConversa(c.chave)
        }
        val (texto, lidas) = Mensagens.leitura(msgs)
        caixa.marcarLidas(lidas)
        return ResultadoExtra(texto, continuar = lidas.isNotEmpty())
    }

    private fun responder(nome: String?, texto: String): ResultadoExtra {
        val c = if (nome != null) {
            caixa.acharConversa(nome)
                ?: return ResultadoExtra("Não achei mensagem recente de $nome, senhor. Só consigo responder conversas que estão nas notificações.")
        } else {
            caixa.conversa(caixa.ultima)
                ?: caixa.nomes().singleOrNull()?.let { caixa.conversa(it.first) }
                ?: return ResultadoExtra("Para quem, senhor? Diga, por exemplo: responde o João dizendo que já estou indo.")
        }
        val enviar = c.responder
            ?: return ResultadoExtra("Essa conversa não tem o botão de responder na notificação, senhor.")
        val resposta = Mensagens.ajustarResposta(texto)
        return ResultadoExtra(
            Mensagens.perguntaResposta(c.nome, c.grupo, resposta),
            confirmarAntes = true,
            executar = {
                val ok = enviar(resposta)
                Toast.makeText(
                    context,
                    if (ok) "JARVIS: resposta enviada para ${c.nome}" else "JARVIS: não consegui enviar a resposta",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }
}
