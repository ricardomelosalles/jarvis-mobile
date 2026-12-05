package com.jarvis.mobile

import com.jarvis.mobile.Regras.ComandoLocal
import com.jarvis.mobile.Regras.PalavraOuvida
import com.jarvis.mobile.Regras.Resposta
import org.junit.Assert.assertEquals
import org.junit.Test

// Testes automáticos: rodam no GitHub a cada build. Se algum falhar, o build fica vermelho
// e a lista mostra exatamente qual frase deu errado.
class RegrasTest {

    private fun cmd(acao: String, vararg dados: Pair<String, Any>) = ComandoLocal(acao, mapOf(*dados))

    private fun <E, R> conferir(nome: String, casos: List<Pair<E, R>>, funcao: (E) -> R) {
        val erros = casos.mapNotNull { (entrada, esperado) ->
            val obtido = funcao(entrada)
            if (obtido == esperado) null else "  $nome: '$entrada' -> $obtido (esperado: $esperado)"
        }
        assertEquals("Falhas:\n" + erros.joinToString("\n"), 0, erros.size)
    }

    @Test
    fun comandosRapidos() {
        conferir("comando", listOf<Pair<String, ComandoLocal?>>(
            "abre o whatsapp" to cmd("abrir_app", "nome" to "whatsapp"),
            "Abre o WhatsApp." to cmd("abrir_app", "nome" to "whatsapp"),
            "abra o aplicativo do pista" to cmd("abrir_app", "nome" to "pista"),
            "abre a câmera" to cmd("abrir_app", "nome" to "câmera"),
            "abre o cronômetro" to cmd("abrir_app", "nome" to "cronômetro"),
            "abre o whatsapp e manda uma mensagem para o joão" to null,
            "liga para minha mãe" to cmd("ligar", "contato" to "minha mãe"),
            "liga pro João Pedro" to cmd("ligar", "contato" to "joão pedro"),
            "ligue para a Antônia" to cmd("ligar", "contato" to "antônia"),
            "liga a lanterna" to null,
            "timer de 5 minutos" to cmd("timer", "segundos" to 300),
            "coloca um timer de 30 segundos" to cmd("timer", "segundos" to 30),
            "timer de um minuto e meio" to cmd("timer", "segundos" to 90),
            "timer de uma hora e meia" to cmd("timer", "segundos" to 5400),
            "timer de meia hora" to cmd("timer", "segundos" to 1800),
            "timer de 2 minutos e 30 segundos" to cmd("timer", "segundos" to 150),
            "temporizador de dez minutos" to cmd("timer", "segundos" to 600),
            "timer de meio minuto" to cmd("timer", "segundos" to 30),
            "cancela o timer de 5 minutos" to null,
            "desliga o timer" to null,
            "alarme às 6 da manhã" to cmd("alarme", "hora" to 6, "minuto" to 0),
            "alarme às 7 e 15" to cmd("alarme", "hora" to 7, "minuto" to 15),
            "alarme às 7:15" to cmd("alarme", "hora" to 7, "minuto" to 15),
            "alarme 7h15" to cmd("alarme", "hora" to 7, "minuto" to 15),
            "alarme às 7 e meia" to cmd("alarme", "hora" to 7, "minuto" to 30),
            "alarme às 7 horas e 15 minutos" to cmd("alarme", "hora" to 7, "minuto" to 15),
            "alarme às 6 e 45 da tarde" to cmd("alarme", "hora" to 18, "minuto" to 45),
            "alarme para 10 da noite" to cmd("alarme", "hora" to 22, "minuto" to 0),
            "alarme às 12 da noite" to cmd("alarme", "hora" to 0, "minuto" to 0),
            "alarme ao meio-dia" to cmd("alarme", "hora" to 12, "minuto" to 0),
            "alarme à meia-noite" to cmd("alarme", "hora" to 0, "minuto" to 0),
            "alarme para as 2 da madrugada" to cmd("alarme", "hora" to 2, "minuto" to 0),
            "me acorda às 5:40" to cmd("alarme", "hora" to 5, "minuto" to 40),
            "me acorda às cinco e quarenta" to cmd("alarme", "hora" to 5, "minuto" to 40),
            "alarme para uma da tarde" to cmd("alarme", "hora" to 13, "minuto" to 0),
            "alarme amanhã às 6" to cmd("alarme", "hora" to 6, "minuto" to 0),
            "alarme às 22h" to cmd("alarme", "hora" to 22, "minuto" to 0),
            "alarme daqui a 10 minutos" to null,
            "alarme em 10 minutos" to null,
            "alarme em 2 horas" to null,
            "cancela o alarme das 7" to cmd("cancelar_alarme", "hora" to 7, "minuto" to 0),
            "desativa o alarme das 6 e meia" to cmd("cancelar_alarme", "hora" to 6, "minuto" to 30),
            "apaga o despertador" to cmd("cancelar_alarme"),
            "cancelar alarme para 1 hora da manhã" to cmd("cancelar_alarme", "hora" to 1, "minuto" to 0),
            "desativa o alarme das 5 e 40 da tarde" to cmd("cancelar_alarme", "hora" to 17, "minuto" to 40),
            "pare o alarme" to cmd("cancelar_alarme"),
            "alarme cancelado" to null,
            "alarme às 25 horas" to null,
            "qual a previsão do tempo" to null
        )) { Regras.acaoLocal(it) }
    }

    @Test
    fun respostasSimOuNao() {
        conferir("resposta", listOf(
            "sim" to Resposta.SIM,
            "Sim." to Resposta.SIM,
            "pode mandar" to Resposta.SIM,
            "manda" to Resposta.SIM,
            "mande" to Resposta.SIM,
            "envia" to Resposta.SIM,
            "envie" to Resposta.SIM,
            "pode enviar" to Resposta.SIM,
            "sim senhor" to Resposta.SIM,
            "tá bom" to Resposta.SIM,
            "beleza" to Resposta.SIM,
            "certo" to Resposta.SIM,
            "ok" to Resposta.SIM,
            "OK" to Resposta.SIM,
            "pode ser" to Resposta.SIM,
            "isso" to Resposta.SIM,
            "claro" to Resposta.SIM,
            "pode ligar" to Resposta.SIM,
            "liga" to Resposta.SIM,
            "confirmo" to Resposta.SIM,
            "manda para ela" to Resposta.SIM,
            "com certeza" to Resposta.SIM,
            "positivo" to Resposta.SIM,
            "não" to Resposta.NAO,
            "Não." to Resposta.NAO,
            "não manda" to Resposta.NAO,
            "pode cancelar" to Resposta.NAO,
            "cancela" to Resposta.NAO,
            "espera" to Resposta.NAO,
            "para" to Resposta.NAO,
            "pare" to Resposta.NAO,
            "não pode" to Resposta.NAO,
            "negativo" to Resposta.NAO,
            "deixa pra lá" to Resposta.NAO,
            "não, espera" to Resposta.NAO,
            "sim, não, espera" to Resposta.NAO,
            "errado" to Resposta.NAO,
            "nem pensar" to Resposta.NAO,
            "" to Resposta.NAO_ENTENDI,
            "hum" to Resposta.NAO_ENTENDI,
            "o quê" to Resposta.NAO_ENTENDI,
            "repete" to Resposta.NAO_ENTENDI
        )) { Regras.confirmacao(it) }
    }

    @Test
    fun perguntaDaHora() {
        conferir("perguntaDaHora", listOf(
            "que horas são" to true,
            "Que horas são?" to true,
            "que horas são agora" to true,
            "hora" to true,
            "horas" to true,
            "Jarvis, que horas são?" to true,
            "me diz as horas" to true,
            "que horas abre o mercado" to false,
            "que horas é o jogo do ABC hoje" to false,
            "a que horas eu tenho que sair" to false,
            "quantas horas faltam para o natal" to false
        )) { Regras.perguntaHora(it) }
    }

    @Test
    fun perguntaDaData() {
        conferir("perguntaDaData", listOf(
            "que dia é hoje" to true,
            "Que dia é hoje?" to true,
            "qual a data de hoje" to true,
            "que dia é o feriado" to false,
            "qual a data do jogo" to false
        )) { Regras.perguntaData(it) }
    }

    @Test
    fun trocarVoz() {
        conferir("trocarVoz", listOf(
            "muda a voz" to true,
            "troca a voz" to true,
            "fala com outra voz" to true,
            "próxima voz" to true,
            "muda o volume" to false,
            "qual a sua voz" to false
        )) { Regras.pedeTrocarVoz(it) }
    }

    @Test
    fun vozDoCelular() {
        conferir("vozDoCelular", listOf(
            "volta para a voz do celular" to true,
            "usa a voz normal" to true,
            "muda a voz" to false
        )) { Regras.pedeVozDoCelular(it) }
    }

    @Test
    fun perguntasDoPista() {
        conferir("perguntasDoPista", listOf(
            "quantos km eu já corri" to true,
            "quantos quilômetros eu já fiz" to true,
            "quanto eu já corri" to true,
            "qual meu ritmo" to true,
            "qual meu ritmo agora" to true,
            "qual o meu pace" to true,
            "como está a corrida" to true,
            "qual meu tempo de corrida" to true,
            "qual a distância de Natal a Recife" to false,
            "quanto tempo eu levo para correr 10 km" to false,
            "qual a melhor estratégia para minha corrida de domingo" to false,
            "eu corrigi o texto" to false,
            "me dá uma dica de corrida" to false
        )) { Regras.ehPerguntaPista(it) }
    }

    @Test
    fun pedidoDeAtualizacao() {
        conferir("atualizacao", listOf(
            "atualiza" to true,
            "Jarvis, atualiza" to true,
            "atualize-se" to true,
            "se atualiza" to true,
            "atualiza o app" to true,
            "procura atualização" to true,
            "tem atualização?" to true,
            "verifica se tem atualização" to true,
            "instala a atualização" to true,
            "tem atualização nova" to true,
            "qual a última atualização do jogo" to false,
            "atualiza minha agenda" to false,
            "me dá uma atualização do placar" to false
        )) { Regras.pedeAtualizar(it) }
    }

    @Test
    fun contatos() {
        val agenda = listOf(
            "Antônia Araújo",
            "Mãe",
            "João Pedro",
            "Pedro Henrique",
            "Joana",
            "Thaís",
            "Tais Academia",
            "Luiz Carlos",
            "Ana Paula",
            "Anabel",
            "Ana",
            "Kelly",
            "Queila",
            "Ricardo Trabalho",
            "Monique Maia",
            "Jeovane",
            "Madrugada 245",
            "Neto",
            "Ernesto",
            "Marcos",
            "Márcio",
            "Paulo",
            "Paula",
            "Rafael",
            "Rafaela",
            "Daniel",
            "Daniela",
            "Gabriel",
            "Gabriela",
            "Pai",
            "Dr. Fernando"
        )
        conferir("contato", listOf<Pair<String, String?>>(
            "Antônia" to "Antônia Araújo",
            "Antônia Araújo" to "Antônia Araújo",
            "antonia araujo da silva" to "Antônia Araújo",
            "minha mãe" to "Mãe",
            "mãe" to "Mãe",
            "meu pai" to "Pai",
            "Pedro" to "Pedro Henrique",
            "João Pedro" to "João Pedro",
            "João" to "João Pedro",
            "Joana" to "Joana",
            "Thaís" to "Thaís",
            "Tais" to "Thaís",
            "Luis Carlos" to "Luiz Carlos",
            "Ana" to "Ana",
            "Ana Paula" to "Ana Paula",
            "Kelly" to "Kelly",
            "Keli" to "Kelly",
            "Monique" to "Monique Maia",
            "Jeovani" to "Jeovane",
            "Neto" to "Neto",
            "Marcos" to "Marcos",
            "Márcio" to "Márcio",
            "Paulo" to "Paulo",
            "Paula" to "Paula",
            "Rafael" to "Rafael",
            "Rafaela" to "Rafaela",
            "Daniel" to "Daniel",
            "Gabriela" to "Gabriela",
            "Fernando" to "Dr. Fernando",
            "Madrugada" to "Madrugada 245",
            "Roberto" to null,
            "Zé" to null,
            "Carla" to null
        )) { falado -> Regras.escolherContato(agenda, falado)?.let { agenda[it] } }
    }

    @Test
    fun numerosDoWhatsapp() {
        conferir("numero", listOf(
            ("84 99999-1234" to "84") to "5584999991234",
            ("(84) 99999-1234" to "11") to "5584999991234",
            ("+55 84 99999-1234" to "84") to "5584999991234",
            ("99999-1234" to "84") to "5584999991234",
            ("3222-1234" to "84") to "558432221234",
            ("084 99999 1234" to "84") to "5584999991234",
            ("0 41 84 99999 1234" to "84") to "5584999991234",
            ("55 99999-1234" to "84") to "5555999991234",
            ("5584999991234" to "84") to "5584999991234",
            ("+1 415 555 0100" to "84") to "14155550100"
        )) { (numero, ddd) -> Regras.numeroWhatsapp(numero, ddd) }
    }

    @Test
    fun dddMaisComum() {
        assertEquals("84", Regras.dddMaisComum(listOf("84 99999-1111", "(84) 98888-2222", "11 97777-3333")))
        assertEquals("11", Regras.dddMaisComum(listOf("11 99999-1111", "+55 11 98888-2222", "84 97777-3333")))
        assertEquals("84", Regras.dddMaisComum(emptyList()))
    }

    @Test
    fun palavraJarvis() {
        data class Caso(val texto: String, val palavras: List<PalavraOuvida>, val musica: Boolean)
        conferir("jarvis", listOf(
            Caso("jarvis", listOf(PalavraOuvida("jarvis", 0.97, 1.0, 1.5)), false) to true,
            Caso("jarvis", listOf(PalavraOuvida("jarvis", 0.85, 1.0, 1.5)), false) to true,
            Caso("jarvis", listOf(PalavraOuvida("jarvis", 0.75, 1.0, 1.5)), false) to false,
            Caso("jarvis", listOf(PalavraOuvida("jarvis", 0.93, 1.0, 1.5)), true) to false,
            Caso("jarvis", listOf(PalavraOuvida("jarvis", 0.985, 1.0, 1.5)), true) to true,
            // curtinho demais: "garçom", "já vi", "chave"
            Caso("jarvis", listOf(PalavraOuvida("jarvis", 1.0, 1.0, 1.3)), false) to false,
            Caso("jarvis", listOf(PalavraOuvida("jarvis", 1.0, 1.0, 1.4)), false) to true,
            Caso("jarvis", listOf(PalavraOuvida("jarvis", 1.0, 1.0, 2.6)), false) to false,
            Caso("[unk] jarvis", listOf(PalavraOuvida("[unk]", 1.0, 0.0, 0.4), PalavraOuvida("jarvis", 0.95, 0.75, 1.25)), false) to true,
            Caso("[unk] jarvis", listOf(PalavraOuvida("[unk]", 1.0, 0.0, 0.4), PalavraOuvida("jarvis", 0.95, 0.5, 1.0)), false) to false,
            Caso("jarvis [unk]", listOf(PalavraOuvida("jarvis", 1.0, 0.0, 0.5), PalavraOuvida("[unk]", 1.0, 0.55, 1.0)), false) to false,
            Caso("jarvis jarvis", listOf(PalavraOuvida("jarvis", 1.0, 0.8, 1.25), PalavraOuvida("jarvis", 1.0, 1.3, 1.7)), false) to false,
            Caso("[unk] [unk] jarvis", listOf(PalavraOuvida("[unk]", 1.0, 0.0, 0.5), PalavraOuvida("[unk]", 1.0, 0.6, 1.2), PalavraOuvida("jarvis", 0.97, 2.0, 2.5)), false) to true,
            Caso("[unk] [unk] jarvis", listOf(PalavraOuvida("[unk]", 1.0, 0.0, 0.5), PalavraOuvida("[unk]", 1.0, 0.6, 1.2), PalavraOuvida("jarvis", 0.78, 2.0, 2.5)), false) to false,
            Caso("[unk] jarvis [unk]", listOf(PalavraOuvida("[unk]", 1.0, 0.0, 0.5), PalavraOuvida("jarvis", 0.99, 0.55, 1.0), PalavraOuvida("[unk]", 1.0, 1.05, 1.5)), false) to false,
            Caso("[unk] [unk] jarvis", listOf(PalavraOuvida("jarvis", 0.99, 2.0, 2.5)), false) to false,
            Caso("[unk] [unk] jarvis [unk]", listOf(PalavraOuvida("[unk]", 1.0, 0.0, 0.5), PalavraOuvida("[unk]", 1.0, 0.6, 1.0), PalavraOuvida("jarvis", 0.99, 1.5, 2.0), PalavraOuvida("[unk]", 1.0, 2.1, 2.5)), false) to false,
            Caso("[unk] [unk] jarvis [unk]", listOf(PalavraOuvida("[unk]", 1.0, 0.0, 0.5), PalavraOuvida("[unk]", 1.0, 0.6, 1.0), PalavraOuvida("jarvis", 0.99, 1.5, 2.0), PalavraOuvida("[unk]", 1.0, 2.4, 2.8)), false) to true,
            Caso("[unk] [unk]", listOf(PalavraOuvida("[unk]", 1.0, 0.0, 0.5), PalavraOuvida("[unk]", 1.0, 0.6, 1.0)), false) to false
        )) { Regras.decidirJarvis(it.texto, it.palavras, it.musica).acordar }
    }

    // Volume a cada 20 ms: (de, até, nível) em segundos; fora dos trechos fica o ruído de fundo
    private fun volume(fundo: Double, total: Double, vararg trechos: Triple<Double, Double, Double>): Regras.VolumeOuvido {
        val v = Regras.VolumeOuvido()
        val n = Math.round(total / 0.02).toInt()
        for (i in 0 until n) {
            val t = i * 0.02 + 0.01
            val nivel = trechos.firstOrNull { t >= it.first && t < it.second }?.third ?: fundo
            // o ruído oscila um pouco, como no microfone de verdade
            v.adicionarQuadro(nivel * (if (i % 3 == 0) 1.2 else if (i % 3 == 1) 0.85 else 1.0))
        }
        return v
    }

    @Test
    fun jarvisSozinhoOuNoMeioDaConversa() {
        val jarvis = listOf(PalavraOuvida("jarvis", 1.0, 2.0, 2.55))
        data class Cena(val nome: String, val vol: Regras.VolumeOuvido)
        conferir("volume", listOf(
            Cena("casa em silêncio", volume(200.0, 3.2, Triple(2.0, 2.55, 3000.0))) to true,
            Cena("ventilador forte", volume(1500.0, 3.2, Triple(2.0, 2.55, 6000.0))) to true,
            Cena("rua, fala baixa", volume(1000.0, 3.2, Triple(2.0, 2.55, 3500.0))) to true,
            Cena("conversa, pausa e Jarvis", volume(200.0, 3.2, Triple(0.5, 1.5, 3000.0), Triple(2.0, 2.55, 3000.0))) to true,
            Cena("'já vamos sair'", volume(200.0, 3.2, Triple(2.0, 2.55, 3000.0), Triple(2.55, 3.1, 2800.0))) to false,
            Cena("'chama o Jarvis'", volume(200.0, 3.2, Triple(1.2, 2.0, 3000.0), Triple(2.0, 2.55, 3000.0))) to false,
            Cena("acabou de ligar (pouco histórico)", volume(200.0, 1.2, Triple(0.4, 0.95, 3000.0))) to true
        )) { c ->
            val palavras = if (c.nome.startsWith("acabou")) listOf(PalavraOuvida("jarvis", 1.0, 0.4, 0.95)) else jarvis
            Regras.decidirJarvis("jarvis", palavras, false, c.vol).acordar
        }
        // O motivo aparece na tela para ajudar a ajustar
        val d = Regras.decidirJarvis("jarvis", jarvis, false, volume(200.0, 3.2, Triple(2.0, 2.55, 3000.0), Triple(2.55, 3.1, 2800.0)))
        assertEquals("a fala continuou logo depois", d.motivo)
    }

    @Test
    fun volumeDoMicrofone() {
        // 0,2 s de som (como o microfone entrega) viram 10 pedaços de 20 ms
        val v = Regras.VolumeOuvido()
        val som = ShortArray(3200) { if (it % 2 == 0) 1000 else -1000 }
        v.adicionar(som, 3200)
        assertEquals(10L, v.total)
        v.adicionar(som, 100) // pedaço incompleto fica esperando o resto
        assertEquals(10L, v.total)
        v.adicionar(som, 220)
        assertEquals(11L, v.total)
        assertEquals(14.5, Regras.percentil(listOf(10.0, 20.0, 30.0, 40.0), 15.0), 1e-9)
    }

    // Volume simulado: fala varia como síla
