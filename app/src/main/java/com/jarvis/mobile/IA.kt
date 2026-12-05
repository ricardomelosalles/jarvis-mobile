package com.jarvis.mobile

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// O que a IA devolve: uma resposta falada e/ou uma ação para o celular.
// audio = a resposta já falada com a voz premium (MP3 em base64), quando pedida.
data class RespostaIA(
    val texto: String,
    val acao: String?,
    val dados: JSONObject,
    val audio: String? = null,
    val vozNaoConfigurada: Boolean = false
)

// Conversa com a função "jarvis" no Supabase, que fala com o Claude e com a voz do Google
object IA {

    class ErroVoz(val naoConfigurada: Boolean, mensagem: String) : Exception(mensagem)

    fun perguntar(
        mensagens: List<Pair<String, String>>,
        voz: String? = null,
        aoTerminar: (Result<RespostaIA>) -> Unit
    ) {
        Thread {
            val resultado = runCatching {
                val lista = JSONArray()
                mensagens.forEach { (papel, texto) ->
                    lista.put(JSONObject().put("role", papel).put("content", texto))
                }
                val corpo = JSONObject()
                    .put("mensagens", lista)
                    .put("memoria", JSONArray(Memoria.lista()))
                if (!voz.isNullOrBlank()) corpo.put("voz", voz)

                val (codigo, json) = enviar(corpo, 8_000, 30_000)
                if (codigo !in 200..299) error(json.optString("erro", "erro $codigo"))
                val acao = json.optString("acao").ifBlank { null }
                val resposta = json.optString("resposta")
                if (acao == null && resposta.isBlank()) error("resposta vazia")
                RespostaIA(
                    texto = resposta,
                    acao = acao,
                    dados = json.optJSONObject("dados") ?: JSONObject(),
                    audio = json.optString("audio").ifBlank { null },
                    vozNaoConfigurada = json.optBoolean("voz_nao_configurada", false)
                )
            }
            Handler(Looper.getMainLooper()).post { aoTerminar(resultado) }
        }.start()
    }

    // Pede só a fala de uma frase (MP3 em base64). Responde na thread em que foi chamada.
    fun sintetizarAgora(texto: String, voz: String): String {
        val (codigo, json) = enviar(JSONObject().put("falar", texto).put("voz", voz), 3_000, 6_000)
        val audio = json.optString("audio")
        if (codigo in 200..299 && audio.isNotBlank()) return audio
        val erro = json.optString("erro", "erro $codigo")
        throw ErroVoz(erro == "voz_nao_configurada", erro)
    }

    private fun enviar(corpo: JSONObject, tempoConexao: Int, tempoLeitura: Int): Pair<Int, JSONObject> {
        if (BuildConfig.JARVIS_URL.isBlank()) error("endereço da IA não configurado")
        val con = URL(BuildConfig.JARVIS_URL).openConnection() as HttpURLConnection
        try {
            con.requestMethod = "POST"
            con.connectTimeout = tempoConexao
            con.readTimeout = tempoLeitura
            con.doOutput = true
            con.setRequestProperty("content-type", "application/json; charset=utf-8")
            con.setRequestProperty("x-jarvis-token", BuildConfig.JARVIS_TOKEN)
            con.outputStream.use { it.write(corpo.toString().toByteArray(Charsets.UTF_8)) }
            val codigo = con.responseCode
            val fluxo = if (codigo in 200..299) con.inputStream else con.errorStream
            val texto = fluxo?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = try { JSONObject(texto) } catch (e: Exception) { JSONObject() }
            return codigo to json
        } finally {
            con.disconnect()
        }
    }
}
