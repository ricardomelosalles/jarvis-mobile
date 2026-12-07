package com.jarvis.mobile

import com.jarvis.mobile.Tempo.Dia
import com.jarvis.mobile.Tempo.Pedido
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Testes da previsão do tempo ("Jarvis, vai chover amanhã?")
class TempoTest {

    @Test
    fun entenderPerguntas() {
        val casos = listOf(
            "previsão do tempo" to Pedido(Dia.HOJE, null, false),
            "Jarvis, qual a previsão do tempo para amanhã?" to Pedido(Dia.AMANHA, null, false),
            "como está o tempo?" to Pedido(Dia.HOJE, null, false),
            "como vai ficar o tempo amanhã" to Pedido(Dia.AMANHA, null, false),
            "vai chover hoje?" to Pedido(Dia.HOJE, null, true),
            "vai chover amanhã?" to Pedido(Dia.AMANHA, null, true),
            "será que vai chover depois de amanhã" to Pedido(Dia.DEPOIS, null, true),
            "qual a chance de chuva amanhã" to Pedido(Dia.AMANHA, null, true),
            "qual a temperatura agora" to Pedido(Dia.AGORA, null, false),
            "quantos graus está fazendo" to Pedido(Dia.HOJE, null, false),
            "tá calor lá fora?" to Pedido(Dia.AGORA, null, false),
            "como está o tempo em Natal" to Pedido(Dia.HOJE, "Natal", false),
            "vai chover em São Paulo amanhã?" to Pedido(Dia.AMANHA, "São Paulo", true),
            "previsão do tempo para Recife" to Pedido(Dia.HOJE, "Recife", false),
            "temperatura em João Pessoa" to Pedido(Dia.HOJE, "João Pessoa", false),
            "e o tempo amanhã?" to Pedido(Dia.AMANHA, null, false),
            // Não são clima
            "quanto tempo falta para o natal" to null,
            "quanto tempo de corrida" to null,
            "qual a temperatura do sol" to null,
            "que horas são" to null,
            "toca chuva de prata" to null,
            "tempo de cozimento do arroz" to null
        )
        val erros = casos.mapNotNull { (f, esperado) ->
            val r = Tempo.entender(f)
            if (r == esperado) null else "  '$f' -> $r (esperado $esperado)"
        }
        assertTrue("Perguntas erradas:\n" + erros.joinToString("\n"), erros.isEmpty())
    }

    private val dados = Tempo.Previsao(
        "Parnamirim", 29.4, 2,
        listOf(31.2, 30.0, 29.6), listOf(24.1, 23.8, 24.0), listOf(20, 65, 40), listOf(2, 81, 3)
    )

    @Test
    fun frases() {
        assertEquals(
            "Agora em Parnamirim faz 29 graus, parcialmente nublado. Hoje, máxima de 31 e mínima de 24 graus, parcialmente nublado, e 20 por cento de chance de chuva.",
            Tempo.frase(Pedido(Dia.HOJE, null, false), dados)
        )
        assertEquals(
            "Amanhã em Parnamirim: máxima de 30 e mínima de 24 graus, com pancadas de chuva, e 65 por cento de chance de chuva.",
            Tempo.frase(Pedido(Dia.AMANHA, null, false), dados)
        )
        assertEquals("Agora em Parnamirim faz 29 graus, parcialmente nublado.", Tempo.frase(Pedido(Dia.AGORA, null, false), dados))
        assertEquals(
            "Sim, deve chover amanhã em Parnamirim: 65 por cento de chance. Temperatura com máxima de 30 e mínima de 24 graus.",
            Tempo.frase(Pedido(Dia.AMANHA, null, true), dados)
        )
        assertEquals(
            "Não deve chover hoje em Parnamirim: só 20 por cento de chance. Temperatura com máxima de 31 e mínima de 24 graus.",
            Tempo.frase(Pedido(Dia.HOJE, null, true), dados)
        )
        assertTrue(Tempo.frase(Pedido(Dia.DEPOIS, null, true), dados).startsWith("Pode chover depois de amanhã"))
    }

    @Test
    fun naoRoubaComandosDosOutros() {
        listOf(
            "pausa a música", "toca Legião Urbana", "começa a corrida", "qual meu ritmo", "lê minhas mensagens",
            "timer de 5 minutos", "alarme às 6", "abre o WhatsApp"
        ).forEach { f -> assertEquals(f, null, Tempo.entender(f)) }
        // E a música / corrida / mensagens não pegam perguntas de clima
        listOf("vai chover amanhã", "previsão do tempo", "como está o tempo em Natal").forEach { f ->
            assertEquals(f, null, Musica.entender(f))
            assertEquals(f, null, Corrida.entender(f))
            assertEquals(f, null, Mensagens.entender(f))
        }
    }

    @Test
    fun enderecos() {
        assertTrue(Tempo.urlCidade("São Paulo").contains("name=S%C3%A3o+Paulo"))
        assertTrue(Tempo.urlPrevisao(-5.9156, -35.2628).contains("latitude=-5.9156&longitude=-35.2628"))
    }
}
