package com.jarvis.mobile

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// Conversa com a função "jarvis" no Supabase, que fala com o Claude
object IA {

    fun perguntar(mensagens: List<Pair<String, String>>, aoTerminar: (Result<String>) -> Unit) {
        Thread {
            val resultado = runCatching {
                if (BuildConfig.JARVIS_URL.isBlank()) error("endereço da IA não configurado")
                val con = URL(BuildConfig.JARVIS_URL).openConnection() as HttpURLConnection
                con.requestMethod = "POST"
                con.connectTimeout = 10_000
                con.readTimeout = 30_000
                con.doOutput = true
                con.setRequestProperty("content-type", "application/json; charset=utf-8")
                con.setRequestProperty("x-jarvis-token", BuildConfig.JARVIS_TOKEN)

                val lista = JSONArray()
                mensagens.forEach { (papel, texto) ->
                    lista.put(JSONObject().put("role", papel).put("content", texto))
                }
                val corpo = JSONObject().put("mensagens", lista).toString()
                con.outputStream.use { it.write(corpo.toByteArray(Charsets.UTF_8)) }

                val codigo = con.responseCode
                val fluxo = if (codigo in 200..299) con.inputStream else con.errorStream
                val texto = fluxo?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                con.disconnect()

                val json = try { JSONObject(texto) } catch (e: Exception) { JSONObject() }
                if (codigo !in 200..299) error(json.optString("erro", "erro $codigo"))
                json.optString("resposta").ifBlank { error("resposta vazia") }
            }
            Handler(Looper.getMainLooper()).post { aoTerminar(resultado) }
        }.start()
    }
}
