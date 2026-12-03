package com.jarvis.mobile

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import java.text.Normalizer
import java.util.Locale

// Memória do JARVIS: fatos que o Ricardo pediu para lembrar (ficam guardados no celular)
object Memoria {
    private const val LIMITE = 60
    private var prefs: SharedPreferences? = null

    fun iniciar(context: Context) {
        if (prefs == null) {
            prefs = context.applicationContext.getSharedPreferences("jarvis_memoria", Context.MODE_PRIVATE)
        }
    }

    fun lista(): List<String> {
        val texto = prefs?.getString("fatos", "[]") ?: "[]"
        val arr = try { JSONArray(texto) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).mapNotNull { arr.optString(it).ifBlank { null } }
    }

    private fun salvar(lista: List<String>) {
        prefs?.edit()?.putString("fatos", JSONArray(lista).toString())?.apply()
    }

    fun lembrar(fato: String): String {
        val f = fato.trim().trimEnd('.')
        if (f.isBlank()) return "O que você quer que eu lembre?"
        val atual = lista().toMutableList()
        if (atual.any { normalizar(it) == normalizar(f) }) return "Isso eu já sei."
        atual.add(f)
        while (atual.size > LIMITE) atual.removeAt(0)
        salvar(atual)
        return "Pode deixar, vou lembrar disso."
    }

    fun esquecer(assunto: String): String {
        val a = normalizar(assunto)
        val atual = lista()
        if (a.isBlank() || atual.isEmpty()) return "Não tenho nada guardado sobre isso."
        if (a in listOf("tudo", "todas", "todos", "tudo que sabe", "tudo sobre mim")) {
            salvar(emptyList())
            return "Pronto, apaguei tudo o que eu sabia sobre você."
        }
        val palavras = a.split(" ").filter { it.length >= 4 }
        val ficam = atual.filterNot { fato ->
            val n = normalizar(fato)
            n.contains(a) || (palavras.isNotEmpty() && palavras.all { it in n })
        }
        val apagados = atual.size - ficam.size
        if (apagados == 0) return "Não encontrei nada guardado sobre $assunto."
        salvar(ficam)
        return if (apagados == 1) "Pronto, esqueci." else "Pronto, esqueci $apagados coisas sobre isso."
    }

    fun listar(): String {
        val l = lista()
        if (l.isEmpty()) return "Ainda não guardei nada sobre você. É só dizer: Jarvis, lembra que..."
        val primeiros = l.takeLast(8)
        val resto = l.size - primeiros.size
        return "Eu sei que: " + primeiros.joinToString("; ") + "." +
            (if (resto > 0) " E mais $resto coisas." else "")
    }

    private fun normalizar(s: String): String =
        Normalizer.normalize(s.lowercase(Locale("pt", "BR")), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
}
