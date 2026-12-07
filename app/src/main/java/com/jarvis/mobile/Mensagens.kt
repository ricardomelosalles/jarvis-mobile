package com.jarvis.mobile

// Mensagens do WhatsApp: entende o pedido, guarda as mensagens que chegam
// pelas notificações e monta o que o JARVIS vai ler em voz alta.
// Não usa nada do Android, para poder ser testado no computador.
object Mensagens {

    // ---------- 1) Entender o pedido ----------

    sealed class Pedido {
        object Contar : Pedido()                                  // "tenho mensagem nova?"
        data class Ler(val nome: String?) : Pedido()              // "lê minhas mensagens" / "lê as mensagens do João"
        data class Responder(val nome: String?, val texto: String) : Pedido() // "responde o João dizendo que já vou"
    }

    private const val MSG = "(mensagem|mensagens|msg|whatsapp|zap|recado|recados)"

    private val contar = Regex(
        "^(jarvis )?(eu )?(tem|tenho|chegou|chegaram|recebi|ha|existe|alguma|algum|nova|novas|quem)\\b.*\\b$MSG\\b.*$"
    )
    private val ler = Regex(
        "^(jarvis )?(pode |por favor )?(me )?(le|leia|ler|lendo|mostra|mostre|quais)\\b.*\\b$MSG\\b.*$"
    )
    private val meConta = Regex("^(jarvis )?(pode )?me (fala|diz|conta)\\b.*\\b$MSG\\b.*$")
    // "o que o João mandou", "o que a Maria falou no zap" (só vale se existir conversa com esse nome)
    private val oQueMandou = Regex("^(?:(?:jarvis )?(?:le|leia|me fala|me diz|fala|diz)\\s+(?:pra mim |para mim )?)?o que (o |a )?(.+?) (mandou|mandaram|disse|falou|escreveu)\\b.*$")
    private val doNome = Regex("\\b$MSG (do|da|de|dos|das) (.+)$")
    // Aplicado na fala original, para a resposta manter acentos e pontuação
    private val responder = Regex(
        "^(?:jarvis[,]?\\s+)?(?:responde|responda|responder)\\s*(?:(?:pro|pra|para|ao|à|a|o)\\s+)?(.*?)\\s*\\b(dizendo|falando|escrevendo|com|assim|que)\\b[:,]?\\s*(?:que\\s+)?(.+)$",
        RegexOption.IGNORE_CASE
    )
    // Pedidos para mandar mensagem nova (já existem e vão para a IA)
    private val enviar = Regex("\\b(manda|mande|mandar|envia|envie|enviar|escreve|escreva|escrever)\\b")

    private val naoNome = setOf("novas", "nova", "nao lidas", "de hoje", "agora", "ai", "pra mim", "para mim", "whatsapp", "zap")
    private val pronomes = setOf("ele", "ela", "eles", "elas", "voce", "vc", "eu", "senhor", "ce")

    // existe: diz se há conversa com esse nome (para "o que o João disse" não roubar perguntas da IA)
    fun entender(fala: String, existe: (String) -> Boolean = { true }): Pedido? {
        val f = Regras.normalizar(fala)
        if (f.isBlank()) return null

        responder.find(fala.trim().trimEnd('.'))?.let { m ->
            val texto = m.groupValues[3].trim()
            if (texto.isBlank()) return null
            val nome = limparNome(Regras.normalizar(m.groupValues[1]))
            return Pedido.Responder(nome, texto)
        }
        if (enviar.containsMatchIn(f)) return null

        oQueMandou.find(f)?.let { m ->
            val nome = limparNome(m.groupValues[2])
            if (nome != null && nome !in pronomes && existe(nome)) return Pedido.Ler(nome)
        }
        if (ler.matches(f) || meConta.matches(f)) {
            return Pedido.Ler(nomeDoPedido(f))
        }
        if (f in setOf("mensagem", "mensagens", "minhas mensagens", "mensagens novas", "novas mensagens", "mensagem nova")) return Pedido.Contar
        if (contar.matches(f)) {
            val nome = nomeDoPedido(f)
            return if (nome != null) Pedido.Ler(nome) else Pedido.Contar
        }
        return null
    }

    private fun nomeDoPedido(f: String): String? = doNome.find(f)?.let { limparNome(it.groupValues[3]) }

    private fun limparNome(s: String): String? {
        val n = s.trim()
            .replace(Regex("^((a|as|o|os) )?(ultima |ultimas )?(mensagem|mensagens|msg|recado) (do|da|de|dos|das)\\s+"), "")
            .replace(Regex("^(whatsapp|zap)\\s+(do|da|de|dos|das)\\s+"), "")
            .replace(Regex("\\b(no|do|pelo) (whatsapp|zap)\\b"), "")
            .replace(Regex("^(o|a|os|as|do|da|de|pro|pra|para)\\s+"), "")
            .replace(Regex("\\b(novas?|nao lidas|de hoje|agora|ai|por favor)$"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (n.isBlank() || n in naoNome || n in pronomes || n.split(" ").size > 4) return null
        return n
    }

    // ---------- 2) Caixa com as mensagens recebidas ----------

    data class Msg(
        val conversa: String,      // chave da conversa (uma por notificação)
        val nomeConversa: String,  // contato ou nome do grupo
        val remetente: String,     // quem escreveu (no grupo, cada pessoa)
        val texto: String,
        val quando: Long,
        val grupo: Boolean
    )

    class Conversa(val chave: String, var nome: String, var grupo: Boolean) {
        val msgs = mutableListOf<Msg>()
        val lidas = mutableSetOf<String>()       // já lidas em voz alta pelo JARVIS
        var responder: ((String) -> Boolean)? = null
        var atualizada = 0L
    }

    class Caixa(private val limitePorConversa: Int = 30, private val limiteConversas: Int = 30) {
        private val conversas = LinkedHashMap<String, Conversa>()
        private val enviados = mutableListOf<Pair<String, Long>>() // respostas do JARVIS (não ler de volta)
        var ultima: String? = null                                  // última conversa lida (para "responde dizendo...")
            private set

        private fun id(m: Msg) = "${m.quando}|${m.remetente}|${m.texto}"

        @Synchronized
        fun receber(chave: String, nome: String, grupo: Boolean, msgs: List<Msg>, responder: ((String) -> Boolean)?, agora: Long) {
            val c = conversas.getOrPut(chave) { Conversa(chave, nome, grupo) }
            c.nome = nome
            c.grupo = grupo
            if (responder != null) c.responder = responder
            c.atualizada = agora
            val ja = c.msgs.map { id(it) }.toMutableSet()
            for (m in msgs.sortedBy { it.quando }) {
                if (m.texto.isBlank() || ehEnviada(m, agora)) continue
                if (ja.add(id(m))) c.msgs.add(m)
            }
            while (c.msgs.size > limitePorConversa) c.lidas.remove(id(c.msgs.removeAt(0)))
            if (c.msgs.isEmpty()) conversas.remove(chave)
            while (conversas.size > limiteConversas) {
                val velha = conversas.values.minByOrNull { it.atualizada } ?: break
                conversas.remove(velha.chave)
            }
        }

        // O Ricardo abriu a conversa no WhatsApp (a notificação sumiu): já foi lida
        @Synchronized
        fun remover(chave: String) {
            conversas.remove(chave)
        }

        @Synchronized
        fun limpar() {
            conversas.clear()
            ultima = null
        }

        private fun ehEnviada(m: Msg, agora: Long): Boolean {
            enviados.removeAll { agora - it.second > 10 * 60_000L }
            return enviados.any { Regras.normalizar(it.first) == Regras.normalizar(m.texto) }
        }

        @Synchronized
        fun anotarEnviada(texto: String, agora: Long) {
            enviados.add(texto to agora)
        }

        // Mensagens ainda não lidas pelo JARVIS, da mais antiga para a mais nova
        @Synchronized
        fun novas(): List<Msg> = conversas.values.flatMap { c -> c.msgs.filter { id(it) !in c.lidas } }.sortedBy { it.quando }

        @Synchronized
        fun daConversa(chave: String): List<Msg> = conversas[chave]?.msgs?.toList() ?: emptyList()

        @Synchronized
        fun marcarLidas(msgs: List<Msg>) {
            for (m in msgs) conversas[m.conversa]?.lidas?.add(id(m))
            msgs.lastOrNull()?.let { ultima = it.conversa }
        }

        @Synchronized
        fun nomes(): List<Pair<String, String>> = conversas.values.map { it.chave to it.nome }

        // Conversa pelo nome falado ("João", "grupo da família"); null se nenhuma servir
        @Synchronized
        fun acharConversa(falado: String): Conversa? {
            val lista = conversas.values.toList()
            val sem = falado.replace(Regex("^(o )?grupo\\b\\s*(da|do|de)?\\s*"), "").trim()
            // "responde o grupo": o grupo que mandou mensagem por último
            if (sem.isBlank()) return lista.filter { it.grupo }.maxByOrNull { it.atualizada }
            val i = Regras.escolherContato(lista.map { it.nome }, sem) ?: return null
            return lista[i]
        }

        @Synchronized
        fun conversa(chave: String?): Conversa? = chave?.let { conversas[it] }
    }

    // ---------- 3) O que o JARVIS fala ----------

    private const val MAX_LER = 8            // mensagens lidas de uma vez
    private const val MAX_CARACTERES = 220   // mensagem muito longa é resumida

    // "O senhor tem 3 mensagens novas: 2 do João e 1 do grupo Família."
    fun resumo(novas: List<Msg>): String {
        if (novas.isEmpty()) return "Nenhuma mensagem nova, senhor."
        val porConversa = novas.groupBy { it.conversa }.values.sortedByDescending { l -> l.maxOf { it.quando } }
        val total = novas.size
        val inicio = if (total == 1) "O senhor tem 1 mensagem nova" else "O senhor tem $total mensagens novas"
        val partes = porConversa.take(4).map { l ->
            val m = l.first()
            val de = if (m.grupo) "do grupo ${m.nomeConversa}" else "de ${m.nomeConversa}"
            "${l.size} $de"
        }
        val resto = porConversa.size - 4
        val lista = juntar(partes + if (resto > 0) listOf("mais $resto conversas") else emptyList())
        return "$inicio: $lista. Quer que eu leia?"
    }

    // Lê as mensagens agrupadas por conversa. Devolve o texto e as mensagens que foram lidas.
    fun leitura(msgs: List<Msg>): Pair<String, List<Msg>> {
        if (msgs.isEmpty()) return "Nenhuma mensagem nova, senhor." to emptyList()
        val lidas = msgs.sortedBy { it.quando }.takeLast(MAX_LER)
        val sobra = msgs.size - lidas.size
        val sb = StringBuilder()
        if (sobra > 0) sb.append("São ${msgs.size} mensagens, vou ler as $MAX_LER mais recentes. ")
        var conversaAtual: String? = null
        var remetenteAtual: String? = null
        for (m in lidas) {
            val conteudo = conteudo(m.texto)
            if (m.conversa != conversaAtual) {
                if (m.grupo) {
                    sb.append("No grupo ${m.nomeConversa}, ${m.remetente} ")
                } else {
                    sb.append("${m.remetente} ")
                }
                conversaAtual = m.conversa
                remetenteAtual = m.remetente
            } else if (m.remetente != remetenteAtual) {
                sb.append("${m.remetente} ")
                remetenteAtual = m.remetente
            } else {
                sb.append("E ")
            }
            sb.append(conteudo).append(" ")
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim() to lidas
    }

    // "📷 Foto" -> "mandou uma foto."   "Oi, tudo bem?" -> "disse: Oi, tudo bem?"
    fun conteudo(texto: String): String {
        val limpo = semEmoji(texto)
        val n = Regras.normalizar(limpo)
        val midia = when {
            n.startsWith("mensagem de voz") || n == "audio" || n.startsWith("audio ") -> "mandou um áudio."
            n == "foto" || n.startsWith("foto ") -> "mandou uma foto."
            n == "video" || n.startsWith("video ") -> "mandou um vídeo."
            n == "figurinha" -> "mandou uma figurinha."
            n == "gif" -> "mandou um gif."
            n.startsWith("localizacao") -> "mandou uma localização."
            n.startsWith("cartao de contato") || n == "contato" -> "mandou um contato."
            n.startsWith("documento") || Regex("\\.(pdf|docx?|xlsx?|pptx?)$").containsMatchIn(n.replace(" ", ".")) -> "mandou um documento."
            n == "esta mensagem foi apagada" || n == "mensagem apagada" -> "apagou uma mensagem."
            else -> null
        }
        if (midia != null) return midia
        if (limpo.isBlank()) return "mandou um emoji."
        var t = limpo
        if (t.length > MAX_CARACTERES) {
            t = t.take(MAX_CARACTERES).substringBeforeLast(' ') + ", e continua"
        }
        t = t.trimEnd()
        if (!t.endsWith(".") && !t.endsWith("!") && !t.endsWith("?")) t += "."
        return "disse: $t"
    }

    private fun semEmoji(s: String): String =
        s.replace(Regex("[\\p{So}\\p{Sk}\\p{Cs}\\p{Co}\\u200D\\uFE0F\\u20E3]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun juntar(itens: List<String>): String = when (itens.size) {
        0 -> ""
        1 -> itens[0]
        else -> itens.dropLast(1).joinToString(", ") + " e " + itens.last()
    }

    // "Respondo para o João: já estou indo?"
    fun perguntaResposta(nome: String, grupo: Boolean, texto: String): String {
        val para = if (grupo) "no grupo $nome" else "para $nome"
        val t = texto.trim().trimEnd('.')
        return if (t.endsWith("?") || t.endsWith("!")) "Respondo $para: $t Posso enviar?" else "Respondo $para: $t?"
    }

    // Primeira letra maiúscula e ponto final na resposta ditada
    fun ajustarResposta(texto: String): String {
        val t = texto.trim()
        if (t.isEmpty()) return t
        return t.replaceFirstChar { it.uppercase() }
    }
}
