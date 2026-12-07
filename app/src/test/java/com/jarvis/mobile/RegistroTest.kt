package com.jarvis.mobile

import com.jarvis.mobile.Regras.PalavraOuvida
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

// Testes do registro de teste do "Jarvis" ("Jarvis, manda o registro")
class RegistroTest {

    @Test
    fun pedidosDoRegistro() {
        val enviar = listOf(
            "manda o registro" to true,
            "Jarvis, envia o registro" to true,
            "compartilha o registro do Jarvis" to true,
            "mostra o registro" to true,
            "manda mensagem para o João" to false,
            "registro de ponto" to false,
            "apaga o registro" to false
        )
        val apagar = listOf(
            "apaga o registro" to true,
            "limpa o registro" to true,
            "manda o registro" to false,
            "apaga a nota" to false
        )
        val erros = enviar.mapNotNull { (f, e) -> if (Registro.pedeEnviar(f) == e) null else "  enviar '$f' -> ${!e}" } +
            apagar.mapNotNull { (f, e) -> if (Registro.pedeApagar(f) == e) null else "  apagar '$f' -> ${!e}" }
        assertEquals("Falhas:\n" + erros.joinToString("\n"), 0, erros.size)
    }

    @Test
    fun linhasDoRegistro() {
        val p = listOf(PalavraOuvida("[unk]", 1.0, 0.0, 0.4), PalavraOuvida("jarvis", 0.876, 1.0, 1.35))
        val ignorado = Registro.linhaJarvis(0L, false, "palavra curta, 0,35 s", p, "[unk] jarvis", false)
        assertEquals(true, ignorado.contains("ignorado | conf 0,88 | 0,35 s | palavra curta, 0,35 s | \"[unk] jarvis\""))
        val aceito = Registro.linhaJarvis(0L, true, null, listOf(PalavraOuvida("jarvis", 1.0, 1.0, 1.55)), "jarvis", true)
        assertEquals(true, aceito.contains("ACEITO | conf 1,00 | 0,55 s | música tocando | \"jarvis\""))
    }

    @Test
    fun guardaSoAsUltimasLinhas() {
        val pasta = Files.createTempDirectory("registro").toFile()
        try {
            Registro.iniciar(pasta)
            Registro.apagar()
            for (i in 1..500) Registro.anotar("linha $i")
            val linhas = Registro.texto().trim().split("\n")
            assertEquals(true, linhas.size in 400..450)
            assertEquals("linha 500", linhas.last())
            Registro.apagar()
            assertEquals("", Registro.texto())
        } finally {
            pasta.deleteRecursively()
        }
    }
}
