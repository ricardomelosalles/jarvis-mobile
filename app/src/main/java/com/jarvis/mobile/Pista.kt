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
        // Durante a corrida o Pista fica em segundo plano e pode demorar um pouco: espera até 5 segundos
        main.postDelayed({ fim(null) }, 5000L)
    }

    // Usa as mesmas contas e arredondamentos da tela do Pista (Regras.resumoPista)
    fun resumo(d: JSONObject?): String {
        if (d == null) return "Não consegui falar com o Pista. Ele está aberto?"
        return Regras.resumoPista(
            d.optString("estado"),
            d.optDouble("metros", 0.0),
            d.optDouble("segundos", 0.0),
            d.optDouble("ritmoAtual", Double.NaN),
            d.optDouble("ritmoMedio", Double.NaN)
        )
    }
}
