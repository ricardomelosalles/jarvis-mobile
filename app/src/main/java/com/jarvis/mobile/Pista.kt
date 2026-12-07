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

    private const val COMANDO = "com.pista.corrida.JARVIS_COMANDO"

    fun consultar(context: Context, aoTerminar: (JSONObject?) -> Unit) =
        pedir(context, Intent(PEDIDO).setPackage(PACOTE), 5000L, aoTerminar)

    // "iniciar", "pausar", "continuar" ou "salvar". A resposta traz o "resultado" e o estado da corrida.
    fun comando(context: Context, acao: String, aoTerminar: (JSONObject?) -> Unit) =
        pedir(context, Intent(COMANDO).setPackage(PACOTE).putExtra("acao", acao), 5000L, aoTerminar)

    // Traz o Pista para a tela (o GPS só pode começar com ele aberto)
    fun abrir(context: Context): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(PACOTE) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        return try { context.startActivity(intent); true } catch (e: Exception) { false }
    }

    private var contador = 0

    // Cada pedido leva um número e o Pista devolve o mesmo número: a resposta de um não vai para o outro
    // (o JARVIS consulta a corrida a cada 10 s e pode estar mandando um comando ao mesmo tempo)
    private fun pedir(context: Context, pedido: Intent, esperaMs: Long, aoTerminar: (JSONObject?) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val id = "j" + (++contador) + "_" + System.currentTimeMillis()
        pedido.putExtra("id", id)
        val ehConsulta = pedido.action == PEDIDO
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
                val deQuem = i?.getStringExtra("id")
                // Pista antigo não devolve o número: só serve para consulta
                if (deQuem != id && !(deQuem == null && ehConsulta)) return
                val texto = i?.getStringExtra("dados")
                val json = try {
                    if (texto.isNullOrBlank() || texto == "null") null else JSONObject(texto)
                } catch (e: Exception) { null }
                main.post { fim(json) }
            }
        }
        ContextCompat.registerReceiver(context, receptor, IntentFilter(RESPOSTA), ContextCompat.RECEIVER_EXPORTED)
        context.sendBroadcast(pedido)
        // Durante a corrida o Pista fica em segundo plano e pode demorar um pouco
        main.postDelayed({ fim(null) }, esperaMs)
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
