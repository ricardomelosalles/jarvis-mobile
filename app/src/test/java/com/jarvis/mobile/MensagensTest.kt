package com.jarvis.mobile

import com.jarvis.mobile.Mensagens.Pedido
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Testes das mensagens do WhatsApp ("Jarvis, lê minhas mensagens")
class MensagensTest {

    private fun msg(conversa: String, nome: String, quem: String, texto: String, quando: Long, grupo: Boolean = false) =
        Mensagens.Msg(conversa, nome, quem, texto, quando, grupo)

    @Test
    fun entenderPedidos() {
        val casos = listOf(
            "tenho mensagem nova?" to Pedido.Contar,
            "Jarvis, chegou mensagem?" to Pedido.Contar,
            "alguma mensagem nova" to Pedido.Contar,
            "tem recado pra mim?" to Pedido.Contar,
            "quem me mandou mensagem?" to Pedido.Contar,
            "lê minhas mensagens" to Pedido.Ler(null),
            "leia as mensagens novas" to Pedido.Ler(null),
            "lê as mensagens do WhatsApp" to Pedido.Ler(null),
            "me fala as mensagens" to Pedido.Ler(null),
            "lê as mensagens do João" to Pedido.Ler("joao"),
            "lê as mensagens do whatsapp da Maria" to Pedido.Ler("maria"),
            "tem mensagem da Maria?" to Pedido.Ler("maria"),
            "lê as mensagens do grupo da família" to Pedido.Ler("grupo da familia"),
            "o que o João mandou?" to Pedido.Ler("joao"),
            "lê pra mim o que a Ana mandou" to Pedido.Ler("ana"),
            "mensagens" to Pedido.Contar,
            "responde o grupo dizendo bom dia" to Pedido.Responder("grupo", "bom dia"),
            "responde o João dizendo que já estou indo" to Pedido.Responder("joao", "já estou indo"),
            "Responde a Maria que chego às 8." to Pedido.Responder("maria", "chego às 8"),
            "responde dizendo: tudo bem, obrigado!" to Pedido.Responder(null, "tudo bem, obrigado!"),
            "responde que estou com fome" to Pedido.Responder(null, "estou com fome"),
            "responde a mensagem do Pedro com ok" to Pedido.Responder("pedro", "ok"),
            "responde o Henrique dizendo beleza" to Pedido.Responder("henrique", "beleza"),
            // Não são deste recurso
            "manda mensagem para o João dizendo oi" to null,
            "tem como mandar mensagem pro João?" to null,
            "abre o WhatsApp" to null,
            "que horas são" to null,
            "o que ele disse" to null,
            "fala pro João que eu ligo depois" to null,
            "responde" to null
        )
        val erros = casos.mapNotNull { (f, esperado) ->
            val r = Mensagens.entender(f)
            if (r == esperado) null else "  '$f' -> $r (esperado $esperado)"
        }
        assertTrue("Pedidos errados:\n" + erros.joinToString("\n"), erros.isEmpty())
    }

    @Test
    fun oQueFulanoDisseSoComConversa() {
        // "o que o médico disse sobre..." vai para a IA se não há conversa com "médico"
        assertEquals(null, Mensagens.entender("o que o médico disse sobre o exame") { false })
        assertEquals(Pedido.Ler("joao"), Mensagens.entender("o que o João disse") { it == "joao" })
    }

    @Test
    fun caixaSemRepetirEMarcandoLidas() {
        val caixa = Mensagens.Caixa()
        val m1 = msg("k1", "João", "João", "Oi", 1000)
        val m2 = msg("k1", "João", "João", "Tudo bem?", 2000)
        caixa.receber("k1", "João", false, listOf(m1), null, 1000)
        // O WhatsApp manda a notificação de novo com todas as mensagens
        caixa.receber("k1", "João", false, listOf(m1, m2), null, 2000)
        assertEquals(2, caixa.novas().size)
        caixa.marcarLidas(caixa.novas())
        assertEquals(0, caixa.novas().size)
        assertEquals("k1", caixa.ultima)
        // Chega mais uma: só ela é nova
        val m3 = msg("k1", "João", "João", "Cadê você?", 3000)
        caixa.receber("k1", "João", false, listOf(m1, m2, m3), null, 3000)
        assertEquals(listOf(m3), caixa.novas())
        // Ricardo abriu a conversa no WhatsApp: some
        caixa.remover("k1")
        assertEquals(0, caixa.novas().size)
    }

    @Test
    fun naoLeDeVoltaARespostaEnviada() {
        val caixa = Mensagens.Caixa()
        caixa.anotarEnviada("Já estou indo", 5000)
        caixa.receber("k1", "João", false, listOf(
            msg("k1", "João", "João", "Vem?", 4000),
            msg("k1", "João", "João", "Já estou indo", 5001)
        ), null, 5002)
        assertEquals(listOf("Vem?"), caixa.novas().map { it.texto })
    }

    @Test
    fun acharConversaPeloNome() {
        val caixa = Mensagens.Caixa()
        caixa.receber("k1", "João Silva", false, listOf(msg("k1", "João Silva", "João Silva", "Oi", 1)), null, 1)
        caixa.receber("k2", "Família", true, listOf(msg("k2", "Família", "Maria", "Bom dia", 2, true)), null, 2)
        assertEquals("k1", caixa.acharConversa("joao")?.chave)
        assertEquals("k2", caixa.acharConversa("grupo da familia")?.chave)
        assertEquals("k2", caixa.acharConversa("familia")?.chave)
        assertEquals(null, caixa.acharConversa("pedro"))
        assertEquals("k2", caixa.acharConversa("grupo")?.chave)
    }

    @Test
    fun resumoELeitura() {
        val novas = listOf(
            msg("k1", "João", "João", "Oi", 1),
            msg("k1", "João", "João", "📷 Foto", 2),
            msg("k2", "Família", "Maria", "Bom dia 😀", 3, true),
            msg("k2", "Família", "Pedro", "🎤 Mensagem de voz (0:12)", 4, true)
        )
        assertEquals("O senhor tem 4 mensagens novas: 2 do grupo Família e 2 de João. Quer que eu leia?", Mensagens.resumo(novas))
        assertEquals("O senhor tem 1 mensagem nova: 1 de João. Quer que eu leia?", Mensagens.resumo(novas.take(1)))
        assertEquals("Nenhuma mensagem nova, senhor.", Mensagens.resumo(emptyList()))
        val (texto, lidas) = Mensagens.leitura(novas)
        assertEquals(
            "João disse: Oi. E mandou uma foto. No grupo Família, Maria disse: Bom dia. Pedro mandou um áudio.",
            texto
        )
        assertEquals(4, lidas.size)
    }

    @Test
    fun leituraLimitadaEMensagemLonga() {
        val muitas = (1..12).map { msg("k1", "Ana", "Ana", "Mensagem $it", it.toLong()) }
        val (texto, lidas) = Mensagens.leitura(muitas)
        assertEquals(8, lidas.size)
        assertTrue(texto, texto.startsWith("São 12 mensagens, vou ler as 8 mais recentes. Ana disse: Mensagem 5."))
        val longa = Mensagens.conteudo("palavra ".repeat(60))
        assertTrue(longa, longa.endsWith(", e continua.") && longa.length < 260)
        assertEquals("mandou um emoji.", Mensagens.conteudo("👍"))
        assertEquals("apagou uma mensagem.", Mensagens.conteudo("🚫 Esta mensagem foi apagada"))
    }

    @Test
    fun perguntaAntesDeResponder() {
        assertEquals("Respondo para João: Já estou indo?", Mensagens.perguntaResposta("João", false, Mensagens.ajustarResposta("já estou indo")))
        assertEquals("Respondo no grupo Família: Ok?", Mensagens.perguntaResposta("Família", true, "Ok."))
        assertEquals("Respondo para Ana: Você vem? Posso enviar?", Mensagens.perguntaResposta("Ana", false, "Você vem?"))
    }
}
