package com.jarvis.mobile

import android.content.Context
import android.widget.Toast

// O que o JARVIS responde e faz depois de um recurso extra
data class ResultadoExtra(
    val fala: String,
    val continuar: Boolean = false,          // ouve mais 5 s sem "Jarvis" depois de falar
    val executar: (() -> Unit)? = null,      // roda depois da fala (ou depois do "sim", se confirmarAntes)
    val confirmarAntes: Boolean = false
)

// Recursos novos ficam aqui, para não mexer no Assistente a cada etapa.
// Hoje: mensagens do WhatsApp (ler e responder).
class Extras(private val context: Context) {

    private val caixa get() = LeitorNotificacoes.caixa
    private var pedido: Mensagens.Pedido? = null
    private var ofertaLeituraAte = 0L // depois de "Quer que eu leia?", um "sim" lê as mensagens

    // Este pedido é para os extras? (chamado antes de tratar)
    fun entende(fala: String): Boolean {
        val oferta = System.currentTimeMillis() < ofertaLeituraAte
        ofertaLeituraAte = 0L
        if (oferta && Regras.confirmacao(fala) == Regras.Resposta.SIM && Mensagens.entender(fala) == null) {
            pedido = Mensagens.Pedido.Ler(null)
            return true
        }
        pedido = Mensagens.entender(fala) { caixa.acharConversa(it) != null }
        return pedido != null
    }

    fun tratar(fala: String, pronto: (ResultadoExtra) -> Unit) {
        val p = pedido ?: return
        pedido = null
        pronto(mensagens(p))
    }

    // ---------- WhatsApp ----------

    private fun mensagens(p: Mensagens.Pedido): ResultadoExtra {
        if (!LeitorNotificacoes.liberado(context)) {
            return ResultadoExtra(
                "Para ler o WhatsApp, preciso do acesso às notificações. Vou abrir a configuração: ative o JARVIS.",
                executar = { LeitorNotificacoes.abrirConfiguracao(context) }
            )
        }
        return when (p) {
            is Mensagens.Pedido.Contar -> {
                val novas = caixa.novas()
                if (novas.isNotEmpty()) ofertaLeituraAte = System.currentTimeMillis() + 20_000L
                ResultadoExtra(Mensagens.resumo(novas), continuar = novas.isNotEmpty())
            }
            is Mensagens.Pedido.Ler -> ler(p.nome)
            is Mensagens.Pedido.Responder -> responder(p.nome, p.texto)
        }
    }

    private fun ler(nome: String?): ResultadoExtra {
        val msgs = if (nome == null) {
            caixa.novas()
        } else {
            val c = caixa.acharConversa(nome)
                ?: return ResultadoExtra("Não tenho mensagens novas de $nome, senhor.")
            caixa.daConversa(c.chave)
        }
        val (texto, lidas) = Mensagens.leitura(msgs)
        caixa.marcarLidas(lidas)
        return ResultadoExtra(texto, continuar = lidas.isNotEmpty())
    }

    private fun responder(nome: String?, texto: String): ResultadoExtra {
        val c = if (nome != null) {
            caixa.acharConversa(nome)
                ?: return ResultadoExtra("Não achei mensagem recente de $nome, senhor. Só consigo responder conversas que estão nas notificações.")
        } else {
            caixa.conversa(caixa.ultima)
                ?: caixa.nomes().singleOrNull()?.let { caixa.conversa(it.first) }
                ?: return ResultadoExtra("Para quem, senhor? Diga, por exemplo: responde o João dizendo que já estou indo.")
        }
        val enviar = c.responder
            ?: return ResultadoExtra("Essa conversa não tem o botão de responder na notificação, senhor.")
        val resposta = Mensagens.ajustarResposta(texto)
        return ResultadoExtra(
            Mensagens.perguntaResposta(c.nome, c.grupo, resposta),
            confirmarAntes = true,
            executar = {
                val ok = enviar(resposta)
                Toast.makeText(
                    context,
                    if (ok) "JARVIS: resposta enviada para ${c.nome}" else "JARVIS: não consegui enviar a resposta",
                    Toast.LENGTH_SHORT
                ).show()
            }
        )
    }
}
