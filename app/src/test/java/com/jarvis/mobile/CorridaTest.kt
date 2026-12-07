package com.jarvis.mobile

import com.jarvis.mobile.Corrida.Acao
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Testes da corrida por voz no Pista ("Jarvis, começa a corrida")
class CorridaTest {

    @Test
    fun entenderComandos() {
        val casos = listOf(
            "começa a corrida" to Acao.INICIAR,
            "Jarvis, inicia a corrida" to Acao.INICIAR,
            "iniciar corrida" to Acao.INICIAR,
            "pode começar a corrida" to Acao.INICIAR,
            "começa o treino" to Acao.INICIAR,
            "inicia a corrida no Pista" to Acao.INICIAR,
            "vamos correr" to Acao.INICIAR,
            "começar a correr" to Acao.INICIAR,
            "pausa a corrida" to Acao.PAUSAR,
            "pausar corrida" to Acao.PAUSAR,
            "dá uma pausa na corrida" to Acao.PAUSAR,
            "continua a corrida" to Acao.CONTINUAR,
            "retoma a corrida" to Acao.CONTINUAR,
            "volta a correr" to Acao.CONTINUAR,
            "encerra a corrida" to Acao.ENCERRAR,
            "termina a corrida" to Acao.ENCERRAR,
            "finaliza o treino" to Acao.ENCERRAR,
            "para a corrida" to Acao.ENCERRAR,
            "salva a corrida" to Acao.ENCERRAR,
            "terminei a corrida" to Acao.ENCERRAR,
            // Não são comandos: perguntas vão para o Pista ou para a IA
            "como está a corrida" to null,
            "quanto tempo de corrida" to null,
            "para a corrida de domingo qual a melhor estratégia" to null,
            "qual o meu ritmo" to null,
            "abre o Pista" to null,
            "pausa" to null,
            "continua" to null,
            "me dá uma dica de corrida" to null,
            "começa a música" to null
        )
        val erros = casos.mapNotNull { (f, esperado) ->
            val r = Corrida.entender(f)
            if (r == esperado) null else "  '$f' -> $r (esperado $esperado)"
        }
        assertTrue("Comandos errados:\n" + erros.joinToString("\n"), erros.isEmpty())
        // Nenhum comando de corrida pode virar pedido de mensagem do WhatsApp, e vice-versa
        casos.forEach { (f, _) -> if (Corrida.entender(f) != null) assertEquals(f, null, Mensagens.entender(f)) }
    }

    @Test
    fun avisoDeCadaQuilometro() {
        assertEquals("1 quilômetro. Último quilômetro em 6 minutos e 5 segundos.", Corrida.avisoKm(1, 365.0, 365.0))
        assertEquals(
            "2 quilômetros em 12 minutos e 10 segundos. Último quilômetro em 6 minutos e 5 segundos.",
            Corrida.avisoKm(2, 730.0, 365.0)
        )
        assertEquals("Encerro e salvo a corrida de 5,27 quilômetros em 32 minutos e 15 segundos?", Corrida.perguntaEncerrar(5274.6, 1935.4))
    }

    @Test
    fun monitorAvisaSoQuilometroNovo() {
        val m = Corrida.Monitor()
        // JARVIS ligou com a corrida já no km 3: não repete o km 3
        assertEquals(null, m.ler("running", 3, 1100.0, 360.0, true))
        assertEquals(null, m.ler("running", 3, 1100.0, 360.0, true))
        assertEquals("4 quilômetros em 18 minutos e 20 segundos. Último quilômetro em 6 minutos.", m.ler("running", 4, 1100.0, 360.0, true))
        assertEquals(null, m.ler("running", 4, 1100.0, 360.0, true))
        // Pista sem responder por um momento: não esquece onde estava
        assertEquals(null, m.ler(null, 0, 0.0, 0.0, true))
        assertEquals(null, m.ler("paused", 4, 1100.0, 360.0, true))
        // GPS pulou 2 km de uma vez: fala só o último
        assertEquals("6 quilômetros em 18 minutos e 20 segundos. Último quilômetro em 6 minutos.", m.ler("running", 6, 1100.0, 360.0, true))
        // Voz desligada no Pista: não fala, mas acompanha
        assertEquals(null, m.ler("running", 7, 1100.0, 360.0, false))
        assertEquals(null, m.ler("running", 7, 1100.0, 360.0, true))
        // Corrida salva: a próxima começa do zero
        assertEquals(null, m.ler("idle", 0, 0.0, 0.0, true))
        assertEquals(false, m.acompanhando)
        m.comecou()
        assertEquals(null, m.ler("running", 0, 0.0, 0.0, true))
        assertEquals("1 quilômetro. Último quilômetro em 5 minutos e 50 segundos.", m.ler("running", 1, 350.0, 350.0, true))
    }

    @Test
    fun respostasDoPista() {
        assertEquals("Iniciando a corrida no Pista, senhor.", Corrida.resposta(Acao.INICIAR, "iniciando", "idle"))
        assertEquals("A corrida está pausada, senhor. Diga: continua a corrida.", Corrida.resposta(Acao.INICIAR, "ja", "paused"))
        assertEquals("Corrida pausada, senhor.", Corrida.resposta(Acao.PAUSAR, "ok", "paused"))
        assertEquals("Não tem corrida em andamento no Pista, senhor.", Corrida.resposta(Acao.PAUSAR, "ja", "idle"))
        assertEquals("Corrida retomada, senhor.", Corrida.resposta(Acao.CONTINUAR, "ok", "running"))
        assertEquals("Corrida salva no Pista, senhor.", Corrida.resposta(Acao.ENCERRAR, "salva", "idle"))
        assertEquals("Não consegui falar com o Pista, senhor. Ele está aberto?", Corrida.resposta(Acao.PAUSAR, null, null))
        assertEquals(Corrida.PRECISA_ATUALIZAR, Corrida.resposta(Acao.PAUSAR, "desconhecido", "running"))
    }
}
