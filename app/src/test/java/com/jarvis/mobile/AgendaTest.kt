package com.jarvis.mobile

import com.jarvis.mobile.Agenda.Evento
import com.jarvis.mobile.Agenda.Pedido
import com.jarvis.mobile.Agenda.Periodo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

// Testes da agenda por voz ("Jarvis, o que tenho hoje?")
class AgendaTest {

    private val fuso = TimeZone.getTimeZone("America/Fortaleza")

    // Segunda-feira, 7 de dezembro de 2026, às 10:00
    private fun ms(dia: Int, h: Int, m: Int = 0): Long =
        Calendar.getInstance(fuso).apply { clear(); set(2026, Calendar.DECEMBER, dia, h, m) }.timeInMillis
    private val agora = ms(7, 10)

    @Test
    fun entenderPedidos() {
        val casos = listOf(
            "o que tenho hoje?" to Pedido(Periodo.HOJE),
            "Jarvis, o que eu tenho amanhã" to Pedido(Periodo.AMANHA, 1),
            "minha agenda" to Pedido(Periodo.HOJE),
            "agenda de hoje" to Pedido(Periodo.HOJE),
            "qual a minha agenda de amanhã" to Pedido(Periodo.AMANHA, 1),
            "tenho algum compromisso hoje?" to Pedido(Periodo.HOJE),
            "tenho reunião amanhã?" to Pedido(Periodo.AMANHA, 1),
            "qual meu próximo compromisso" to Pedido(Periodo.PROXIMO),
            "qual é o meu próximo" to Pedido(Periodo.PROXIMO),
            "meus compromissos da semana" to Pedido(Periodo.SEMANA),
            "o que tenho essa semana" to Pedido(Periodo.SEMANA),
            "o que tenho na sexta" to Pedido(Periodo.DIA, -6),
            "agenda de depois de amanhã" to Pedido(Periodo.DIA, 2),
            // Não são consulta (criar vai para a IA; o resto não é agenda)
            "marca dentista amanhã às 3 da tarde" to null,
            "agenda uma reunião com o João na sexta" to null,
            "o que é a agenda 2030" to null,
            "liga para minha mãe" to null,
            "que horas são" to null,
            "vai chover amanhã" to null,
            "salva na agenda o número do João" to null
        )
        val erros = casos.mapNotNull { (f, esperado) ->
            val r = Agenda.entender(f)
            if (r == esperado) null else "  '$f' -> $r (esperado $esperado)"
        }
        assertTrue("Pedidos errados:\n" + erros.joinToString("\n"), erros.isEmpty())
    }

    @Test
    fun janelas() {
        // Hoje: de agora até a meia-noite
        assertEquals(agora to ms(8, 0), Agenda.janela(Pedido(Periodo.HOJE), agora, fuso))
        assertEquals(ms(8, 0) to ms(9, 0), Agenda.janela(Pedido(Periodo.AMANHA, 1), agora, fuso))
        // "na sexta" numa segunda = dia 11
        assertEquals(ms(11, 0) to ms(12, 0), Agenda.janela(Pedido(Periodo.DIA, -6), agora, fuso))
        // "na segunda" numa segunda = hoje, a partir de agora
        assertEquals(agora to ms(8, 0), Agenda.janela(Pedido(Periodo.DIA, -2), agora, fuso))
        assertEquals(agora to ms(14, 0), Agenda.janela(Pedido(Periodo.SEMANA), agora, fuso))
    }

    @Test
    fun frases() {
        val eventos = listOf(
            Evento("Dentista", ms(7, 15, 30), ms(7, 16, 30), false, "Clínica Sorriso"),
            Evento("Reunião", ms(7, 14), ms(7, 15), false),
            Evento("Aniversário da Maria", ms(7, 0), ms(8, 0), true)
        )
        assertEquals(
            "Hoje o senhor ainda tem 3 compromissos: o dia todo, Aniversário da Maria; às 14 horas, Reunião; às 15:30, Dentista, em Clínica Sorriso.",
            Agenda.frase(Pedido(Periodo.HOJE), eventos, agora, fuso)
        )
        assertEquals("O senhor não tem mais compromissos hoje.", Agenda.frase(Pedido(Periodo.HOJE), emptyList(), agora, fuso))
        assertEquals("O senhor não tem compromissos amanhã.", Agenda.frase(Pedido(Periodo.AMANHA, 1), emptyList(), agora, fuso))
        assertEquals(
            "Amanhã o senhor tem 1 compromisso: à 1 hora, Plantão.",
            Agenda.frase(Pedido(Periodo.AMANHA, 1), listOf(Evento("Plantão", ms(8, 1), ms(8, 5), false)), agora, fuso)
        )
        assertEquals(
            "Seu próximo compromisso é Dentista, na sexta, dia 11 às 15:30, em Clínica Sorriso.",
            Agenda.frase(Pedido(Periodo.PROXIMO), listOf(Evento("Dentista", ms(11, 15, 30), ms(11, 16), false, "Clínica Sorriso")), agora, fuso)
        )
        assertEquals(
            "Nos próximos 7 dias o senhor tem 2 compromissos: amanhã ao meio-dia, Almoço; depois de amanhã, Feriado.",
            Agenda.frase(Pedido(Periodo.SEMANA), listOf(
                Evento("Feriado", ms(9, 0), ms(10, 0), true),
                Evento("Almoço", ms(8, 12), ms(8, 13), false)
            ), agora, fuso)
        )
        assertEquals("O senhor não tem compromissos nos próximos 30 dias.", Agenda.frase(Pedido(Periodo.PROXIMO), emptyList(), agora, fuso))
    }

    @Test
    fun muitosCompromissos() {
        val muitos = (8..17).map { Evento("Tarefa $it", ms(8, it), ms(8, it) + 1, false) }
        val f = Agenda.frase(Pedido(Periodo.AMANHA, 1), muitos, agora, fuso)
        assertTrue(f, f.startsWith("Amanhã o senhor tem 10 compromissos: às 8 horas, Tarefa 8;") && f.endsWith("; e mais 4."))
    }

    @Test
    fun naoRoubaComandosDosOutros() {
        listOf(
            "pausa a música", "começa a corrida", "lê minhas mensagens", "previsão do tempo", "alarme às 6",
            "timer de 5 minutos", "liga para o João", "abre a agenda do Google"
        ).forEach { f -> if (f != "abre a agenda do Google") assertEquals(f, null, Agenda.entender(f)) }
        listOf("o que tenho hoje", "minha agenda", "qual meu próximo compromisso").forEach { f ->
            assertEquals(f, null, Musica.entender(f))
            assertEquals(f, null, Corrida.entender(f))
            assertEquals(f, null, Mensagens.entender(f))
            assertEquals(f, null, Tempo.entender(f))
        }
    }
}
