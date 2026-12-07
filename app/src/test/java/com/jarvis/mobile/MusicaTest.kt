package com.jarvis.mobile

import com.jarvis.mobile.Musica.Pedido
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Testes da música por voz ("Jarvis, pausa a música")
class MusicaTest {

    @Test
    fun entenderPedidos() {
        val casos = listOf(
            "pausa a música" to Pedido.Pausar,
            "Jarvis, pausa" to Pedido.Pausar,
            "para a música" to Pedido.Pausar,
            "pausa o Spotify" to Pedido.Pausar,
            "toca a música" to Pedido.Tocar,
            "continua a música" to Pedido.Tocar,
            "continua" to Pedido.Tocar,
            "volta a tocar" to Pedido.Tocar,
            "solta o som" to Pedido.Tocar,
            "toca uma música" to Pedido.Tocar,
            "próxima música" to Pedido.Proxima,
            "próxima" to Pedido.Proxima,
            "pula essa música" to Pedido.Proxima,
            "passa a música" to Pedido.Proxima,
            "outra música" to Pedido.Proxima,
            "música anterior" to Pedido.Anterior,
            "volta uma música" to Pedido.Anterior,
            "aumenta o volume" to Pedido.Aumentar,
            "sobe o som um pouco" to Pedido.Aumentar,
            "mais alto" to Pedido.Aumentar,
            "abaixa o volume" to Pedido.Diminuir,
            "diminui o som" to Pedido.Diminuir,
            "volume no máximo" to Pedido.Volume(100),
            "volume na metade" to Pedido.Volume(50),
            "volume em 30%" to Pedido.Volume(30),
            "coloca o volume em 70 por cento" to Pedido.Volume(70),
            "volume 7" to Pedido.Volume(70),
            "volume cinco" to Pedido.Volume(50),
            "toca Legião Urbana" to Pedido.Buscar("Legião Urbana"),
            "toca música do Zé Ramalho" to Pedido.Buscar("Zé Ramalho"),
            "coloca uma música da Ivete Sangalo" to Pedido.Buscar("Ivete Sangalo"),
            "toca música no XPlayer" to Pedido.TocarNoApp("xplayer"),
            "Jarvis, coloca uma música no XPlayer" to Pedido.TocarNoApp("xplayer"),
            "toca no Spotify" to Pedido.TocarNoApp("spotify"),
            "abre o XPlayer e toca música" to Pedido.TocarNoApp("xplayer"),
            "abre o xplayer e toca" to Pedido.TocarNoApp("xplayer"),
            // Não são deste recurso
            "coloca um timer de 5 minutos" to null,
            "toca o alarme" to null,
            "pausa a corrida" to null,
            "continua a corrida" to null,
            "troca a voz" to null,
            "para" to null,
            "que horas são" to null,
            "liga para o João" to null,
            "qual música está tocando" to null
        )
        val erros = casos.mapNotNull { (f, esperado) ->
            val r = Musica.entender(f)
            if (r == esperado) null else "  '$f' -> $r (esperado $esperado)"
        }
        assertTrue("Pedidos errados:\n" + erros.joinToString("\n"), erros.isEmpty())
    }

    @Test
    fun naoRoubaComandosDosOutros() {
        // Comandos da corrida, do WhatsApp, do alarme e do timer continuam indo para o lugar certo
        listOf(
            "pausa a corrida", "continua a corrida", "começa a corrida", "lê minhas mensagens",
            "responde o João dizendo que já vou", "alarme às 6", "timer de 5 minutos", "coloca um alarme às 7",
            "abre o WhatsApp", "muda a voz", "atualiza", "manda o registro"
        ).forEach { f -> assertEquals(f, null, Musica.entender(f)) }
    }

    @Test
    fun volumeEmPassos() {
        assertEquals(8, Musica.nivel(50, 15))
        assertEquals(15, Musica.nivel(100, 15))
        assertEquals(53, Musica.porcento(8, 15))
        assertEquals(10, Musica.passo(8, 15, true))
        assertEquals(6, Musica.passo(8, 15, false))
        assertEquals(15, Musica.passo(14, 15, true))
        assertEquals(0, Musica.passo(1, 15, false))
        assertEquals("Volume em 53 por cento.", Musica.resposta(Pedido.Aumentar, 53))
        assertEquals("Volume no máximo, senhor.", Musica.resposta(Pedido.Volume(100), 100))
        assertEquals("Procurando Legião Urbana.", Musica.resposta(Pedido.Buscar("Legião Urbana")))
        // "abre o XPlayer" sozinho continua abrindo o app (não dá play)
        assertEquals(null, Musica.entender("abre o XPlayer"))
        assertEquals(null, Musica.entender("toca no alarme"))
    }
}
