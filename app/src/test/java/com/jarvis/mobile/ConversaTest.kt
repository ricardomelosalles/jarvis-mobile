package com.jarvis.mobile

import com.jarvis.mobile.Regras.Desistir
import org.junit.Assert.assertEquals
import org.junit.Test

// Testes de "cancela", "deixa pra lá", "obrigado" e do tempo de espera depois do "Sim, senhor?"
class ConversaTest {

    @Test
    fun palavrasParaCancelar() {
        val casos = listOf(
            "cancela" to Desistir.CANCELAR,
            "Cancela." to Desistir.CANCELAR,
            "cancela isso" to Desistir.CANCELAR,
            "pode cancelar" to Desistir.CANCELAR,
            "deixa pra lá" to Desistir.CANCELAR,
            "Deixa para lá" to Desistir.CANCELAR,
            "esquece" to Desistir.CANCELAR,
            "esquece isso, Jarvis" to Desistir.CANCELAR,
            "Jarvis, cancela" to Desistir.CANCELAR,
            "nada" to Desistir.CANCELAR,
            "nada não" to Desistir.CANCELAR,
            "não" to Desistir.CANCELAR,
            "não é nada" to Desistir.CANCELAR,
            "foi engano" to Desistir.CANCELAR,
            "para" to Desistir.CANCELAR,
            "chega" to Desistir.CANCELAR,
            "obrigado" to Desistir.AGRADECER,
            "Obrigado, Jarvis" to Desistir.AGRADECER,
            "valeu" to Desistir.AGRADECER,
            "era só isso" to Desistir.AGRADECER,
            // Pedidos de verdade não podem ser engolidos pelo "cancela"
            "cancela o alarme das 7" to Desistir.NAO,
            "desativa o alarme" to Desistir.NAO,
            "esquece a conversa" to Desistir.NAO,
            "não manda mensagem para o João" to Desistir.NAO,
            "para quando é o feriado" to Desistir.NAO,
            "deixa uma nota dizendo compra pão" to Desistir.NAO,
            "nada a declarar sobre o jogo de ontem" to Desistir.NAO,
            "obrigado por avisar o João" to Desistir.NAO,
            "que horas são" to Desistir.NAO,
            "" to Desistir.NAO
        )
        val erros = casos.mapNotNull { (fala, esperado) ->
            val obtido = Regras.desistencia(fala)
            if (obtido == esperado) null else "  '$fala' -> $obtido (esperado: $esperado)"
        }
        assertEquals("Falhas:\n" + erros.joinToString("\n"), 0, erros.size)
    }

    @Test
    fun pedidoDeAtualizarComTodasAsFormas() {
        val casos = listOf(
            "atualizar" to true,
            "Atualizar." to true,
            "Jarvis, atualizar" to true,
            "pode atualizar" to true,
            "atualizar o app" to true,
            "atualiza o Jarvis" to true,
            "se atualizar" to true,
            "atualização" to true,
            "faz a atualização" to true,
            "atualizar minha agenda" to false,
            "atualiza o placar" to false,
            "atualizar a planilha do trabalho" to false
        )
        val erros = casos.mapNotNull { (fala, esperado) ->
            val obtido = Regras.pedeAtualizar(fala)
            if (obtido == esperado) null else "  '$fala' -> $obtido (esperado: $esperado)"
        }
        assertEquals("Falhas:\n" + erros.joinToString("\n"), 0, erros.size)
    }

    @Test
    fun esperaDepoisDoSimSenhor() {
        assertEquals(4000L, Regras.esperaPorFalaMs(confirmando = false, viaFone = false))
        assertEquals(5000L, Regras.esperaPorFalaMs(confirmando = false, viaFone = true))
        assertEquals(6000L, Regras.esperaPorFalaMs(confirmando = true, viaFone = false))
        assertEquals(6000L, Regras.esperaPorFalaMs(confirmando = true, viaFone = true))
    }
}
