package com.jarvis.mobile

import java.text.Normalizer
import java.util.Locale

// Regras de decisão do JARVIS, em Kotlin puro (sem Android).
// Ficam separadas para serem testadas automaticamente no GitHub a cada build (RegrasTest.kt).
object Regras {
    private val ptBR = Locale("pt", "BR")

    // ---------- Texto ----------

    // Minúsculas, sem acentos e sem pontuação: "Que horas são?" -> "que horas sao"
    fun normalizar(s: String): String =
        Normalizer.normalize(s.lowercase(ptBR), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    // Igual a normalizar, mas mantém os dois-pontos dos horários ("5:40")
    private fun limpar(s: String): String =
        Normalizer.normalize(s.lowercase(ptBR), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .replace(Regex("[^a-z0-9: ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun numerosPorExtenso(t: String): String {
        val mapa = mapOf(
            "um" to "1", "uma" to "1", "dois" to "2", "duas" to "2", "tres" to "3", "três" to "3",
            "quatro" to "4", "cinco" to "5", "seis" to "6", "sete" to "7", "oito" to "8",
            "nove" to "9", "dez" to "10", "onze" to "11", "doze" to "12", "quinze" to "15",
            "vinte" to "20", "trinta" to "30", "quarenta" to "40", "cinquenta" to "50"
        )
        return t.split(" ").joinToString(" ") { mapa[it] ?: it }
    }

    // Pedidos para desfazer algo ("cancela o alarme") nunca podem virar um alarme ou timer novo
    private val negarAcao = Regex(
        "\\b(cancela|cancelar|cancele|desliga|desligar|desligue|desativa|desativar|desative|" +
            "apaga|apagar|apague|remove|remover|tira|tirar|pare|zera|zerar|exclui|excluir)\\b"
    )

    // ---------- 1) Comandos rápidos, sem IA ----------

    data class ComandoLocal(val acao: String, val dados: Map<String, Any>)

    // Entende "abre o X", "liga para X", "timer de X", "alarme às X" e "cancela o alarme das X"
    fun acaoLocal(fala: String): ComandoLocal? {
        val f = fala.lowercase(ptBR).trim().trimEnd('.', '!', '?')

        Regex("^(?:abre|abra|abrir|abri)\\s+(?:(?:o|a|os|as)\\s+)?(?:(?:app|aplicativo)\\s+)?(?:do\\s+|da\\s+)?(.+)$")
            .find(f)?.takeIf { it.groupValues[1].split(" ").size <= 3 }
            ?.let { return ComandoLocal("abrir_app", mapOf("nome" to it.groupValues[1])) }

        Regex("^(?:liga|ligue|ligar|telefona|telefone)\\s+(?:para|pra|pro)\\s+(?:(?:o|a)\\s+)?(.+)$")
            .find(f)?.takeIf { it.groupValues[1].split(" ").size <= 4 }
            ?.let { return ComandoLocal("ligar", mapOf("contato" to it.groupValues[1])) }

        val t = numerosPorExtenso(limpar(f))
        if (Regex("\\b(timer|temporizador)\\b").containsMatchIn(t)) {
            val seg = segundosDoTimer(t) ?: return null
            return ComandoLocal("timer", mapOf("segundos" to seg))
        }
        if (Regex("\\b(alarme|despertador|me acorda|me acorde|me desperta)\\b").containsMatchIn(t)) {
            // "cancela o alarme das 7": desativa (nunca cria um alarme novo)
            if (negarAcao.containsMatchIn(t)) {
                val h = horarioDoAlarme(negarAcao.replace(t, " ").replace(Regex("\\s+"), " ").trim())
                return ComandoLocal("cancelar_alarme", h?.let { mapOf("hora" to it.first, "minuto" to it.second) } ?: emptyMap())
            }
            val h = horarioDoAlarme(t) ?: return null
            return ComandoLocal("alarme", mapOf("hora" to h.first, "minuto" to h.second))
        }
        return null
    }

    // "timer de 1 minuto e meio" -> 90. Devolve null quando não dá para ter certeza (aí a IA resolve).
    fun segundosDoTimer(textoLimpo: String): Int? {
        val t = numerosPorExtenso(textoLimpo)
        if (negarAcao.containsMatchIn(t)) return null
        var seg = 0
        Regex("(\\d+)\\s*horas?").find(t)?.let { seg += it.groupValues[1].toInt() * 3600 }
        Regex("(\\d+)\\s*min").find(t)?.let { seg += it.groupValues[1].toInt() * 60 }
        Regex("(\\d+)\\s*seg").find(t)?.let { seg += it.groupValues[1].toInt() }
        if (Regex("\\bhoras? e meia\\b").containsMatchIn(t)) seg += 1800
        else if (Regex("\\bmeia hora\\b").containsMatchIn(t)) seg += 1800
        if (Regex("\\bminutos? e meio\\b").containsMatchIn(t)) seg += 30
        else if (Regex("\\bmeio minuto\\b").containsMatchIn(t)) seg += 30
        return if (seg > 0) seg else null
    }

    // "alarme às 7 e 15" -> (7, 15); "6 e 45 da tarde" -> (18, 45); "12 da noite" -> (0, 0)
    fun horarioDoAlarme(textoLimpo: String): Pair<Int, Int>? {
        val t = numerosPorExtenso(textoLimpo)
        if (negarAcao.containsMatchIn(t)) return null
        // Horário relativo ("daqui a 10 minutos", "em 2 horas") fica com a IA, que sabe a hora atual
        if ("daqui" in t || Regex("\\b(em|dentro de)\\s+\\d").containsMatchIn(t)) return null
        if ("minuto" in t && !Regex("\\d\\s*(:|horas?|h)\\s*(e\\s+)?\\d").containsMatchIn(t)) return null
        val m = Regex("(\\d{1,2})(?:\\s*(?::|horas?|h)\\s*(?:e\\s+)?(\\d{1,2}|meia)?|\\s+e\\s+(\\d{1,2}|meia))?")
            .find(t)
        if (m == null) {
            if (Regex("\\bmeia noite\\b").containsMatchIn(t)) return 0 to 0
            if (Regex("\\bmeio dia\\b").containsMatchIn(t)) return 12 to 0
            return null
        }
        var hora = m.groupValues[1].toInt()
        val minTexto = m.groupValues[2].ifEmpty { m.groupValues[3] }
        val minuto = when {
            minTexto.isEmpty() -> 0
            minTexto == "meia" -> 30
            else -> minTexto.toInt()
        }
        val tarde = Regex("\\bda (tarde|noite)\\b").containsMatchIn(t)
        val madrugada = Regex("\\bda (noite|madrugada)\\b").containsMatchIn(t)
        if (hora == 12 && madrugada) hora = 0
        else if (hora in 1..11 && tarde) hora += 12
        if (hora !in 0..23 || minuto !in 0..59) return null
        return hora to minuto
    }

    // ---------- 2) Respostas a "Mando para Fulano?" ----------

    enum class Resposta { SIM, NAO, NAO_ENTENDI }

    private val negativos = setOf(
        "nao", "cancela", "cancelar", "cancele", "cancelado", "espera", "espere", "pare", "nem",
        "negativo", "deixa", "esquece", "errado", "errada", "nunca", "aguarda", "aguarde"
    )
    private val positivos = setOf(
        "sim", "pode", "manda", "mande", "mandar", "envia", "envie", "enviar", "liga", "ligue", "ligar",
        "isso", "confirma", "confirmo", "confirmado", "claro", "ok", "okay", "certo", "certeza", "beleza",
        "blz", "positivo", "bora", "vai", "fechou", "perfeito", "exato", "exatamente", "aham", "uhum",
        "yes", "grava", "gravar", "segue"
    )

    // Na dúvida, nunca envia: qualquer palavra de negação vence ("pode cancelar" = NÃO)
    fun confirmacao(fala: String): Resposta {
        val palavras = normalizar(fala).split(" ").filter { it.isNotBlank() }
        if (palavras.isEmpty()) return Resposta.NAO_ENTENDI
        val frase = " " + palavras.joinToString(" ") + " "
        if (palavras.any { it in negativos } || frase.trim() == "para") return Resposta.NAO
        if (palavras.any { it in positivos } || " ta bom " in frase || " esta bom " in frase || " pode ser " in frase) {
            return Resposta.SIM
        }
        return Resposta.NAO_ENTENDI
    }

    // ---------- 3) Perguntas resolvidas no celular ----------

    // Tira "Jarvis" do começo e "agora/por favor" do fim
    private fun pergunta(fala: String): String =
        normalizar(fala).removePrefix("jarvis ").removeSuffix(" por favor").removeSuffix(" agora").trim()

    private val perguntasDeHora = setOf(
        "que horas sao", "que hora e", "que horas e", "horas", "hora", "quais sao as horas", "que horas",
        "me diz as horas", "me diga as horas", "me fala as horas", "diz as horas", "fala as horas",
        "hora certa", "sabe que horas sao", "voce sabe que horas sao", "qual e a hora", "qual a hora",
        "me diz que horas sao", "me fala que horas sao"
    )
    private val perguntasDeData = setOf(
        "que dia e hoje", "qual a data de hoje", "qual e a data de hoje", "data de hoje", "que dia e",
        "hoje e que dia", "qual a data", "qual e a data", "que data e hoje", "dia de hoje", "que dia e hoje hein"
    )

    // Só a pergunta da hora em si; "que horas abre o mercado?" vai para a IA
    fun perguntaHora(fala: String) = pergunta(fala) in perguntasDeHora
    fun perguntaData(fala: String) = pergunta(fala) in perguntasDeData

    fun pedeTrocarVoz(fala: String): Boolean {
        val f = normalizar(fala)
        return "voz" in f.split(" ") &&
            listOf("muda", "mude", "mudar", "troca", "troque", "trocar", "outra", "proxima").any { it in f.split(" ") }
    }

    fun pedeVozDoCelular(fala: String): Boolean {
        val f = normalizar(fala)
        return listOf("voz do celular", "voz normal", "voz antiga", "voz padrao", "voz do telefone").any { it in f }
    }

    fun pedeEsquecerConversa(fala: String): Boolean {
        val f = normalizar(fala)
        return ("esquece" in f || "esqueca" in f) && "conversa" in f
    }

    // "Cancela", "deixa pra lá", "nada": desiste do pedido na hora, sem passar pela IA.
    // Só vale a frase inteira: "cancela o alarme das 7" continua sendo um comando.
    enum class Desistir { NAO, CANCELAR, AGRADECER }

    private val desistencias = setOf(
        "cancela", "cancelar", "cancele", "cancelado", "cancela isso", "cancela tudo", "pode cancelar",
        "deixa", "deixa pra la", "deixa para la", "deixa quieto", "deixa isso", "esquece", "esquece isso",
        "esqueca", "nada", "nada nao", "nao", "nao nada", "nao e nada", "nao foi nada", "nao precisa",
        "nao quero", "nao quero nada", "para", "pare", "parar", "chega", "foi engano", "engano",
        "errei", "desculpa", "foi sem querer", "sem querer", "ninguem te chamou", "volta a dormir"
    )
    private val agradecimentos = setOf(
        "obrigado", "obrigada", "brigado", "muito obrigado", "valeu", "valeu mesmo", "so isso",
        "era so isso", "e so isso", "ta bom obrigado", "beleza obrigado", "ok obrigado", "tudo certo obrigado"
    )

    fun desistencia(fala: String): Desistir {
        val f = pergunta(fala).removeSuffix(" jarvis").trim()
        return when (f) {
            in desistencias -> Desistir.CANCELAR
            in agradecimentos -> Desistir.AGRADECER
            else -> Desistir.NAO
        }
    }

    // Quanto tempo esperar alguém começar a falar depois do "Sim, senhor?" (antes era o Google
    // que decidia, e às vezes levava 8 s ou mais para o JARVIS voltar a ouvir o "Jarvis")
    fun esperaPorFalaMs(confirmando: Boolean, viaFone: Boolean): Long = when {
        confirmando -> 6000L // "Ligo para Fulano?": dá tempo de pensar
        viaFone -> 5000L
        else -> 4000L
    }

    // "Jarvis, atualiza" / "procura atualização" / "tem atualização?"
    // Aceita "atualiza", "atualize", "atualizar", "se atualiza", "pode atualizar", "atualiza o app"...
    // mas não "atualiza minha agenda" ou "atualiza o placar"
    private val pedidoAtualizar = Regex(
        "^(pode |por favor |da pra |consegue )?(se )?(atualiza|atualize|atualizar)( se)?" +
            "( (o |a )?(app|aplicativo|jarvis|versao|sistema)| voce| agora)?$"
    )

    fun pedeAtualizar(fala: String): Boolean {
        val f = pergunta(fala)
        val palavras = f.split(" ")
        if (pedidoAtualizar.matches(f) || f == "atualizacao") return true
        return "atualizacao" in palavras &&
            listOf("tem", "procura", "procure", "verifica", "verifique", "busca", "busque", "instala", "instale",
                "baixa", "baixe", "existe", "nova", "ha", "faz", "faca").any { it in palavras }
    }

    // Só perguntas claras sobre a corrida em andamento vão para o Pista
    // ("qual a distância de Natal a Recife?" vai para a IA)
    private val chavesPista = listOf(
        "ja corri", "eu corri", "quanto corri", "quantos km eu", "quantos km ja", "quantos quilometros eu",
        "quantos quilometros ja", "quanto tempo de corrida", "tempo de corrida", "meu ritmo", "meu pace",
        "ritmo atual", "ritmo medio", "como esta a corrida", "como ta a corrida", "como esta minha corrida",
        "como ta minha corrida", "distancia percorrida", "minha distancia", "quanto tempo eu to correndo",
        "quanto tempo estou correndo", "quanto tempo eu estou correndo", "km eu ja fiz", "quilometros eu ja fiz"
    )

    fun ehPerguntaPista(fala: String): Boolean {
        val f = " " + normalizar(fala) + " "
        return chavesPista.any { " $it " in f }
    }

    // ---------- 4) Contatos: o nome falado x o nome salvo ----------

    private val ignorarNoNome = setOf("do", "da", "de", "dos", "das", "e", "o", "a", "meu", "minha", "pra", "para")

    // Aproxima a escrita do som em português: Thaís ~ Tais, Kelly ~ Keli, Luiz ~ Luis
    fun fonetica(s: String): String {
        var t = s
        listOf(
            "ph" to "f", "th" to "t", "y" to "i", "w" to "v", "k" to "c", "qu" to "c",
            "ss" to "s", "sc" to "s", "z" to "s", "lh" to "li", "nh" to "ni",
            "ce" to "se", "ci" to "si", "ge" to "je", "gi" to "ji", "ch" to "x"
        ).forEach { (de, para) -> t = t.replace(de, para) }
        t = t.replace("h", "")
        return t.replace(Regex("(.)\\1+"), "$1")
    }

    // As palavras que importam no nome, já convertidas para o som
    // (as palavras ignoradas saem ANTES da conversão: "minha" virava "minia" e atrapalhava)
    private fun tokensNome(s: String): List<String> =
        normalizar(s).split(" ")
            .filter { it.isNotBlank() && it !in ignorarNoNome }
            .map { fonetica(it) }
            .filter { it.isNotBlank() }

    fun parecido(x: String, y: String): Double {
        if (x == y) return 1.0
        if (x.length >= 3 && y.length >= 3 && (x.startsWith(y) || y.startsWith(x))) return 0.9
        return 1.0 - distancia(x, y).toDouble() / maxOf(x.length, y.length)
    }

    private fun distancia(x: String, y: String): Int {
        val ant = IntArray(y.length + 1) { it }
        val atual = IntArray(y.length + 1)
        for (i in 1..x.length) {
            atual[0] = i
            for (j in 1..y.length) {
                val custo = if (x[i - 1] == y[j - 1]) 0 else 1
                atual[j] = minOf(atual[j - 1] + 1, ant[j] + 1, ant[j - 1] + custo)
            }
            System.arraycopy(atual, 0, ant, 0, atual.size)
        }
        return ant[y.length]
    }

    // Nota do contato (maior = melhor). null = não serve.
    // - nome idêntico ganha de todos ("Ana" escolhe "Ana", e não "Ana Paula")
    // - o primeiro nome igual desempata ("Pedro" escolhe "Pedro Henrique", e não "João Pedro")
    // - nome completo falado acha o contato salvo só com o primeiro nome ("Antônia Araújo" acha "Antônia")
    fun notaContato(nomeAgenda: String, falado: String): Double? {
        val a = tokensNome(nomeAgenda)
        val b = tokensNome(falado)
        if (a.isEmpty() || b.isEmpty()) return null
        if (a == b) return 3.0
        val cobertura = b.sumOf { t -> a.maxOf { parecido(it, t) } } / b.size
        val reverso = a.sumOf { t -> b.maxOf { parecido(t, it) } } / a.size
        val primeiroIgual = parecido(a.first(), b.first()) >= 0.85
        val aceite = maxOf(cobertura, if (primeiroIgual && a.size < b.size) reverso * 0.95 else 0.0)
        if (aceite < 0.72) return null
        return aceite + (if (primeiroIgual) 0.05 else 0.0) + 0.1 * reverso
    }

    // Posição do melhor contato na lista, ou null se nenhum servir
    fun escolherContato(nomes: List<String>, falado: String): Int? {
        var melhor: Int? = null
        var melhorNota = 0.0
        nomes.forEachIndexed { i, nome ->
            val n = notaContato(nome, falado) ?: return@forEachIndexed
            if (n > melhorNota) {
                melhorNota = n
                melhor = i
            }
        }
        return melhor
    }

    // ---------- 5) Números de telefone para o WhatsApp ----------

    // Número sem o código do país (55) e sem código de operadora; null se não for possível
    fun semPais(numero: String): String? {
        var d = numero.filter { it.isDigit() }.trimStart('0')
        if (d.startsWith("55") && d.length >= 12) d = d.substring(2)
        else if (d.length >= 12) d = d.substring(2)
        return d.ifBlank { null }
    }

    // Formato do WhatsApp: 55 + DDD + número. Sem DDD na agenda, usa o DDD mais comum dos contatos.
    fun numeroWhatsapp(numero: String, dddPadrao: String): String {
        val bruto = numero.filter { it.isDigit() }
        if (numero.trim().startsWith("+")) return bruto // já vem com o código do país (ex.: +1 de outro país)
        if (bruto.startsWith("55") && bruto.length >= 12) return bruto
        var d = semPais(numero) ?: return bruto
        if (d.length <= 9) d = dddPadrao + d
        return "55$d"
    }

    fun dddMaisComum(numeros: List<String>, padrao: String = "84"): String =
        numeros.mapNotNull { semPais(it)?.takeIf { d -> d.length >= 10 }?.take(2) }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: padrao

    // ---------- 6) Corrida no Pista: mesmos números da tela do Pista ----------

    // Arredonda como o JavaScript do Pista (toFixed e Math.round), para nunca dar diferença
    private fun arred2(x: Double): String =
        java.math.BigDecimal(x).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString().replace('.', ',')
    private fun arredInt(x: Double): Long = kotlin.math.floor(x + 0.5).toLong()

    // Distância como no Pista: 2 casas ("5,27")
    fun kmPista(metros: Double): String = arred2(metros / 1000)

    // Tempo como no Pista (segundos arredondados), falado por extenso
    fun tempoPista(segundos: Double): String {
        val s = arredInt(segundos)
        val h = s / 3600
        val m = s % 3600 / 60
        val seg = s % 60
        val p = mutableListOf<String>()
        if (h > 0) p.add(if (h == 1L) "1 hora" else "$h horas")
        if (m > 0) p.add(if (m == 1L) "1 minuto" else "$m minutos")
        if (seg > 0) p.add(if (seg == 1L) "1 segundo" else "$seg segundos")
        if (p.isEmpty()) return "0 segundos"
        return if (p.size == 1) p[0] else p.dropLast(1).joinToString(", ") + " e " + p.last()
    }

    fun ritmoValido(p: Double) = !p.isNaN() && p > 0 && p <= 1800

    // Ritmo como no Pista (segundos por km arredondados): "6 minutos e 5 segundos"
    fun ritmoPista(p: Double): String {
        val t = arredInt(p)
        val m = t / 60
        val s = t % 60
        val min = if (m == 1L) "1 minuto" else "$m minutos"
        return if (s == 0L) min else min + " e " + (if (s == 1L) "1 segundo" else "$s segundos")
    }

    // Resposta completa: distância, tempo, ritmo atual e ritmo médio (os mesmos 4 números da tela do Pista)
    fun resumoPista(estado: String, metros: Double, segundos: Double, ritmoAtual: Double, ritmoMedio: Double): String {
        if (estado == "idle" || estado.isBlank()) return "Não tem nenhuma corrida em andamento no Pista."
        val partes = mutableListOf<String>()
        if (estado == "paused") partes.add("Corrida pausada.")
        partes.add("Você está com ${kmPista(metros)} quilômetros em ${tempoPista(segundos)}.")
        val atual = ritmoValido(ritmoAtual)
        val medio = ritmoValido(ritmoMedio)
        when {
            atual && medio -> partes.add("Ritmo atual de ${ritmoPista(ritmoAtual)}, e médio de ${ritmoPista(ritmoMedio)} por quilômetro.")
            atual -> partes.add("Ritmo atual de ${ritmoPista(ritmoAtual)} por quilômetro.")
            medio -> partes.add("Ritmo médio de ${ritmoPista(ritmoMedio)} por quilômetro.")
            else -> partes.add("O ritmo aparece depois dos primeiros metros.")
        }
        return partes.joinToString(" ")
    }

    // Quanto tempo a voz do celular leva para falar o texto (com folga). Números viram várias palavras
    // ("5,27" = "cinco vírgula vinte e sete"), por isso cada algarismo conta como 6 letras.
    fun duracaoFalaMs(texto: String, velocidade: Float): Long {
        val digitos = texto.count { it.isDigit() }
        val letras = texto.length + digitos * 5
        val v = if (velocidade <= 0f) 1f else velocidade
        return (letras * 95L / v).toLong() + 3000L
    }

    // ---------- 7) A palavra "Jarvis" ----------
    // Regras calibradas em 2.200 simulações com o mesmo reconhecedor do app (frases em português,
    // ventilador, rua e música): o "Jarvis" vale quando foi dito sozinho, com pausa antes e depois.

    data class PalavraOuvida(val palavra: String, val conf: Double, val inicio: Double, val fim: Double)
    data class DecisaoJarvis(val acordar: Boolean, val motivo: String?)

    // Volume do microfone em pedaços de 20 ms, contados desde que o JARVIS começou a ouvir
    // (o mesmo relógio que o reconhecedor usa para dizer onde cada palavra começa e termina).
    class VolumeOuvido(private val capacidade: Int = 1000) {
        private val quadros = DoubleArray(capacidade)
        var total = 0L
            private set
        private var soma = 0.0
        private var amostras = 0

        // Filtro passa-alta de 300 Hz: tira o ronco do ventilador e o vento batendo no microfone,
        // que antes pareciam "alguém falando" e faziam o JARVIS ignorar o "Jarvis"
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        fun adicionar(som: ShortArray, n: Int) {
            for (i in 0 until n) {
                val x = som[i].toDouble()
                val v = HP_B0 * x + HP_B1 * x1 + HP_B2 * x2 - HP_A1 * y1 - HP_A2 * y2
                x2 = x1; x1 = x; y2 = y1; y1 = v
                soma += v * v
                if (++amostras == AMOSTRAS_POR_QUADRO) {
                    adicionarQuadro(Math.sqrt(soma / AMOSTRAS_POR_QUADRO))
                    soma = 0.0
                    amostras = 0
                }
            }
        }

        fun adicionarQuadro(volume: Double) {
            quadros[(total % capacidade).toInt()] = volume
            total++
        }

        // Pedaços entre os instantes de e ate (em segundos) que ainda estão guardados
        private fun trecho(de: Double, ate: Double): List<Double> {
            val i0 = maxOf((de / QUADRO).toLong(), total - capacidade, 0L)
            val i1 = minOf((ate / QUADRO).toLong(), total)
            return (i0 until i1).map { quadros[(it % capacidade).toInt()] }
        }

        // Volume médio entre de e ate (segundos)
        fun media(de: Double, ate: Double): Double = trecho(de, ate).let { if (it.isEmpty()) 0.0 else it.average() }

        // null = silêncio antes e depois do "Jarvis"; senão, explica o que ouviu em volta
        fun falaPerto(inicio: Double, fim: Double): String? {
            val historico = trecho(inicio - 3.0, inicio)
            val piso = if (historico.size >= 10) percentil(historico, 15.0)
                else percentil(trecho(0.0, fim).ifEmpty { listOf(0.0) }, 10.0)
            var limite = piso * 2.5 + 150.0
            // Ventilador que gira (chega mais forte e mais fraco): usa também o ruído do último 1,5 s
            val recente = trecho(inicio - 1.5, inicio - 0.08)
            if (recente.size >= 10) limite = maxOf(limite, percentil(recente, 15.0) * 2.5 + 150.0)
            fun falando(t: List<Double>) = if (t.isEmpty()) 0.0 else t.count { it > limite }.toDouble() / t.size
            val antes = falando(trecho(maxOf(0.0, inicio - 0.43), maxOf(0.0, inicio - 0.08)))
            val depois = falando(trecho(fim + 0.08, fim + 0.33))
            return when {
                antes > 0.25 -> String.format(ptBR, "tinha alguém falando logo antes: %.0f%%, ruído %.0f", antes * 100, piso)
                depois > 0.25 -> String.format(ptBR, "a fala continuou logo depois: %.0f%%, ruído %.0f", depois * 100, piso)
                else -> null
            }
        }

        companion object {
            const val QUADRO = 0.02
            const val AMOSTRAS_POR_QUADRO = 320 // 20 ms a 16 kHz

            // Coeficientes do passa-alta (biquad, 300 Hz, Q 0,707, 16 kHz), iguais aos da simulação
            private val HP_W = 2 * Math.PI * 300.0 / 16000.0
            private val HP_ALFA = Math.sin(HP_W) / (2 * 0.707)
            private val HP_A0 = 1 + HP_ALFA
            private val HP_B0 = (1 + Math.cos(HP_W)) / 2 / HP_A0
            private val HP_B1 = -(1 + Math.cos(HP_W)) / HP_A0
            private val HP_B2 = (1 + Math.cos(HP_W)) / 2 / HP_A0
            private val HP_A1 = -2 * Math.cos(HP_W) / HP_A0
            private val HP_A2 = (1 - HP_ALFA) / HP_A0
        }
    }

    // Igual ao numpy.percentile (interpolação linear), usado nas simulações
    fun percentil(valores: List<Double>, p: Double): Double {
        val v = valores.sorted()
        val pos = (v.size - 1) * p / 100.0
        val i = pos.toInt()
        val frac = pos - i
        return if (i + 1 < v.size) v[i] + (v[i + 1] - v[i]) * frac else v[i]
    }

    // texto = frase inteira que o reconhecedor ouviu; palavras = cada palavra com confiança e tempo;
    // volume = som em volta (null nos testes que só olham as palavras)
    fun decidirJarvis(
        texto: String,
        palavras: List<PalavraOuvida>,
        musicaTocando: Boolean,
        volume: VolumeOuvido? = null
    ): DecisaoJarvis {
        val falado = texto.split(" ").filter { it.isNotBlank() }
        val minimo = if (musicaTocando) 0.95 else 0.80
        var motivo: String? = null
        palavras.forEachIndexed { i, p ->
            if (p.palavra != "jarvis") return@forEachIndexed
            val duracao = p.fim - p.inicio
            val antes = palavras.getOrNull(i - 1)
            val depois = palavras.getOrNull(i + 1)
            motivo = when {
                p.conf < minimo -> String.format(ptBR, "confiança %.2f", p.conf)
                // "garçom", "já vi", "chave": viram "jarvis" curtinho
                duracao < 0.38 -> String.format(ptBR, "palavra curta, %.2f s", duracao)
                duracao > 1.4 -> String.format(ptBR, "palavra longa, %.2f s", duracao)
                palavras.size != falado.size -> "frase incompleta: ${falado.joinToString(" ")}"
                (antes != null && p.inicio - antes.fim < 0.3) || (depois != null && depois.inicio - p.fim < 0.3) ->
                    "colado em outras palavras: ${falado.joinToString(" ")}"
                // "já vamos sair", "jarra de água": o som parece "Jarvis", mas é o pedaço de uma frase
                else -> volume?.falaPerto(p.inicio, p.fim)
            }
            if (motivo == null) return DecisaoJarvis(true, null)
        }
        return DecisaoJarvis(false, motivo)
    }
}

// Decide quando o áudio do WhatsApp terminou, só pelo volume do microfone (uma leitura a cada 200 ms).
// Validado em 2.000 simulações: casa, ventilador, rua com vento, fala baixa, fala logo no bip e pausa no meio.
class DetectorDeVoz(
    private val silencioFim: Long = 2000L,
    private val esperaMax: Long = 8000L,
    private val duracaoMax: Long = 60000L
) {
    enum class Estado { CONTINUA, TERMINOU, SEM_VOZ }

    private var piso = -1.0
    private var acima = 0
    private var ultimaVoz = 0L
    var falou = false
        private set

    // ms = tempo desde o início da gravação
    fun ler(volume: Double, ms: Long): Estado {
        // O ruído de fundo se ajusta sozinho: desce rápido e sobe devagar,
        // mas só com som que não é voz (antes, a própria voz virava "ruído" e cortava o recado)
        if (volume > 0) {
            when {
                piso < 0 -> piso = minOf(volume, 1500.0)
                volume < piso -> piso = volume
                volume < maxOf(piso * 2.5, 1200.0) -> piso += (volume - piso) * 0.03
            }
        }
        val limiar = maxOf(piso * 2.5, 1200.0)
        acima = if (volume > limiar) acima + 1 else 0
        if (acima >= 2) falou = true // voz = pelo menos 0,4 s seguidos acima do ruído
        if (falou && volume > limiar) ultimaVoz = ms
        return when {
            !falou && ms > esperaMax -> Estado.SEM_VOZ
            falou && ms - ultimaVoz > silencioFim -> Estado.TERMINOU
            ms > duracaoMax -> Estado.TERMINOU
            else -> Estado.CONTINUA
        }
    }
}
