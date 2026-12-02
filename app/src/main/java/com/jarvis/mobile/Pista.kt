package com.jarvis.mobile

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import org.json.JSONObject

// Conversa com o app Pista: pede a distância, o tempo e o ritmo da corrida em andamento
object Pista {
    private const val PACOTE = "com.pista.corrida"
    private const val PEDIDO = "com.pista.corrida.JARVIS_STATUS"
    private const val RESPOSTA = "com.jarvis.mobile.PISTA_STATUS"

    fun ehPergunta(fala: String): Boolean {
        val f = fala.lowercase()
        val chaves = listOf(
            "quilômetro", "quilometro", "km", "distância", "distancia", "quanto eu corri",
            "quanto já corri", "quanto ja corri", "tempo de corrida", "meu ritmo", "meu pace",
            "ritmo atual", "ritmo médio", "como está a corrida", "como tá a corrida",
            "como esta a corrida", "minha corrida", "quanto tempo eu"
        )
        return chaves.any { it in f }
    }

    fun consultar(context: Context, aoTerminar: (JSONObject?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        var respondido = false
        lateinit var receptor: BroadcastReceiver
        val fim: (JSONObject?) -> Unit = { dados ->
            if (!respondido) {
                respondido = true
                try { context.unregisterReceiver(receptor) } catch (e: Exception) {}
                aoTerminar(dados)
            }
        }
        receptor = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                val texto = i?.getStringExtra("dados")
                val json = try {
                    if (texto.isNullOrBlank() || texto == "null") null else JSONObject(texto)
                } catch (e: Exception) { null }
                main.post { fim(json) }
            }
        }
        ContextCompat.registerReceiver(context, receptor, IntentFilter(RESPOSTA), ContextCompat.RECEIVER_EXPORTED)
        context.sendBroadcast(Intent(PEDIDO).setPackage(PACOTE))
        // Se o Pista não responder em 3 segundos, desiste
        main.postDelayed({ fim(null) }, 3000L)
    }

    fun resumo(d: JSONObject?, pergunta: String): String {
        if (d == null) return "Não consegui falar com o Pista. Ele está aberto?"
        val estado = d.optString("estado")
        if (estado == "idle" || estado.isBlank()) return "Não tem nenhuma corrida em andamento no Pista."

        val metros = d.optDouble("metros", 0.0)
        val segundos = d.optDouble("segundos", 0.0).toInt()
        val medio = d.optDouble("ritmoMedio", Double.NaN)
        val atual = d.optDouble("ritmoAtual", Double.NaN)

        val km = String.format(java.util.Locale("pt", "BR"), "%.1f", metros / 1000)
        val partes = mutableListOf<String>()
        if (estado == "paused") partes.add("Corrida pausada.")
        partes.add("Você está com $km quilômetros em ${tempo(segundos)}.")

        val f = pergunta.lowercase()
        if (("atual" in f || "agora" in f) && ritmoValido(atual)) {
            partes.add("Ritmo atual de ${ritmo(atual)} por quilômetro.")
        } else if (ritmoValido(medio)) {
            partes.add("Ritmo médio de ${ritmo(medio)} por quilômetro.")
        }
        return partes.joinToString(" ")
    }

    private fun ritmoValido(p: Double) = !p.isNaN() && p > 0 && p < 1800

    private fun tempo(s: Int): String {
        val h = s / 3600
        val m = s % 3600 / 60
        val seg = s % 60
        val p = mutableListOf<String>()
        if (h > 0) p.add(if (h == 1) "1 hora" else "$h horas")
        if (m > 0) p.add(if (m == 1) "1 minuto" else "$m minutos")
        if (h == 0 && seg > 0) p.add(if (seg == 1) "1 segundo" else "$seg segundos")
        return if (p.isEmpty()) "0 segundos" else p.joinToString(" e ")
    }

    private fun ritmo(p: Double): String {
        val t = p.toInt()
        val m = t / 60
        val s = t % 60
        return if (s == 0) "$m minutos" else "$m minutos e $s"
    }
}
