package com.jarvis.mobile

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Registro de teste do "Jarvis": cada vez que ele ouve algo parecido com "Jarvis", anota se aceitou
// ou ignorou e por quê. Também anota quando acordou e ninguém falou nada (provável chamada falsa).
// "Jarvis, manda o registro" abre o compartilhar do Android para enviar o texto.
// Kotlin puro (sem Android): testado automaticamente em RegistroTest.kt.
object Registro {
    private const val MAX_LINHAS = 400
    private val ptBR = Locale("pt", "BR")
    private var arquivo: File? = null
    private val trava = Any()

    fun iniciar(pasta: File) {
        arquivo = File(pasta, "registro_jarvis.txt")
    }

    // Uma linha por "Jarvis" ouvido: hora, ACEITO/ignorado, confiança, duração, motivo e a frase
    fun linhaJarvis(
        agoraMs: Long,
        aceito: Boolean,
        motivo: String?,
        palavras: List<Regras.PalavraOuvida>,
        texto: String,
        musica: Boolean
    ): String {
        val j = palavras.firstOrNull { it.palavra == "jarvis" }
        val detalhes = if (j == null) "" else
            String.format(ptBR, " | conf %.2f | %.2f s", j.conf, j.fim - j.inicio)
        val porque = if (aceito) "" else " | " + (motivo ?: "sem motivo")
        return hora(agoraMs) + " | " + (if (aceito) "ACEITO" else "ignorado") + detalhes + porque +
            (if (musica) " | música tocando" else "") + " | \"" + texto + "\""
    }

    fun linhaEvento(agoraMs: Long, evento: String): String = hora(agoraMs) + " | " + evento

    private fun hora(ms: Long) = SimpleDateFormat("dd/MM HH:mm:ss", ptBR).format(Date(ms))

    // Guarda a linha no arquivo, mantendo só as últimas 400
    fun anotar(linha: String) {
        val f = arquivo ?: return
        synchronized(trava) {
            try {
                f.appendText(linha + "\n")
                val linhas = f.readLines()
                if (linhas.size > MAX_LINHAS + 50) f.writeText(linhas.takeLast(MAX_LINHAS).joinToString("\n") + "\n")
            } catch (e: Exception) {}
        }
    }

    fun texto(): String = synchronized(trava) {
        try { arquivo?.takeIf { it.exists() }?.readText().orEmpty() } catch (e: Exception) { "" }
    }

    fun apagar() {
        synchronized(trava) { try { arquivo?.delete() } catch (e: Exception) {} }
    }

    // "Jarvis, manda o registro" / "envia o registro do Jarvis" / "compartilha o registro"
    fun pedeEnviar(fala: String): Boolean {
        val p = Regras.normalizar(fala).split(" ")
        return "registro" in p &&
            listOf("manda", "mande", "envia", "envie", "enviar", "mandar", "compartilha", "compartilhe",
                "exporta", "exporte", "mostra", "mostre", "passa", "passe").any { it in p }
    }

    // "Jarvis, apaga o registro" / "limpa o registro"
    fun pedeApagar(fala: String): Boolean {
        val p = Regras.normalizar(fala).split(" ")
        return "registro" in p && listOf("apaga", "apague", "limpa", "limpe", "zera", "zere").any { it in p }
    }
}
