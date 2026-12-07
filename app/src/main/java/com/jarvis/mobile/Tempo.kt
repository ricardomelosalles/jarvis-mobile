package com.jarvis.mobile

import java.net.URLEncoder

// Previsão do tempo por voz ("Jarvis, vai chover amanhã?"), com o Open-Meteo: grátis e sem chave.
// Sem cidade na frase, usa Parnamirim. Kotlin puro (testado em TempoTest.kt).
object Tempo {

    enum class Dia { AGORA, HOJE, AMANHA, DEPOIS }

    data class Pedido(val dia: Dia, val cidade: String?, val chuva: Boolean)

    // Dados que o Open-Meteo devolve (posição 0 = hoje, 1 = amanhã, 2 = depois de amanhã)
    data class Previsao(
        val lugar: String,
        val agora: Double?,
        val codigoAgora: Int?,
        val maxima: List<Double>,
        val minima: List<Double>,
        val chanceChuva: List<Int>,
        val codigo: List<Int>
    )

    const val CIDADE_PADRAO = "Parnamirim"
    const val LAT_PADRAO = -5.9156
    const val LON_PADRAO = -35.2628

    private val perguntas = listOf(
        Regex("\\bprevisao do tempo\\b"),
        Regex("\\bprevisao (?:para|pra|de) (?:hoje|amanha|depois de amanha)\\b"),
        Regex("^(?:jarvis )?(?:qual )?(?:a )?previsao$"),
        Regex("\\b(?:como|qual) (?:esta|ta|vai estar|vai ficar|fica|e|sera|vai ser) o (?:tempo|clima)\\b"),
        Regex("^(?:jarvis )?(?:e )?(?:o )?(?:tempo|clima) (?:hoje|amanha|agora|depois de amanha|la fora|em .+)$"),
        Regex("\\b(?:vai|sera que vai|deve) chover\\b"),
        Regex("\\b(?:chance|previsao|risco|possibilidade) de chuva\\b"),
        Regex("\\b(?:tem|vai ter) chuva\\b"),
        Regex("\\bchove (?:hoje|amanha)\\b"),
        // "qual a temperatura (agora / amanhã / em Natal)"; "temperatura do sol" vai para a IA
        Regex("^(?:jarvis )?(?:qual )?(?:e )?(?:a )?temperatura(?: (?:maxima|minima))?(?: (?:agora|hoje|amanha|la fora|aqui|de hoje|de amanha|em .+|de [a-z]+(?: [a-z]+)?))?$"),
        Regex("^(?:jarvis )?quantos graus(?: (?:esta|ta|faz|vai fazer))?(?: fazendo)?(?: (?:agora|hoje|amanha|la fora|aqui|em .+))?$"),
        Regex("\\b(?:esta|ta|vai fazer|faz) (?:muito )?(?:calor|frio)\\b")
    )
    private val sobreChuva = Regex("\\b(?:chover|chuva|chove)\\b")
    private val naoLugar = setOf("casa", "aqui", "o momento", "momento", "la fora", "a rua", "rua", "o dia", "graus")

    fun entender(fala: String): Pedido? {
        val f = Regras.normalizar(fala)
        if (f.isBlank() || perguntas.none { it.containsMatchIn(f) }) return null
        // "quanto tempo falta", "tempo de corrida" não são clima (não passam pelas perguntas acima)
        val dia = when {
            Regex("\\bdepois de amanha\\b").containsMatchIn(f) -> Dia.DEPOIS
            Regex("\\bamanha\\b").containsMatchIn(f) -> Dia.AMANHA
            Regex("\\b(?:agora|neste momento|nesse momento|la fora)\\b").containsMatchIn(f) -> Dia.AGORA
            else -> Dia.HOJE
        }
        return Pedido(dia, cidade(fala, f), sobreChuva.containsMatchIn(f))
    }

    // "vai chover em São Paulo amanhã" -> "São Paulo" (com acentos, como foi falado)
    private fun cidade(fala: String, f: String): String? {
        val semDia = f.replace(Regex("\\b(?:depois de amanha|amanha|hoje|agora|neste momento|nesse momento|de manha|a tarde|a noite|de noite|por favor)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim()
        val m = Regex("\\b(?:em|no|na|para|pra|pro|de) ((?:sao |santa |santo |rio |porto |belo |campo |nova |novo )?[a-z]+(?: (?:do|da|de|dos|das) [a-z]+| [a-z]+)*)$").find(semDia)
            ?: return null
        var alvo = m.groupValues[1].trim()
        if (alvo in naoLugar || alvo.startsWith("chuva") || alvo.startsWith("tempo") || alvo.startsWith("clima")) return null
        // "temperatura de São Paulo" serve; "chance de chuva" não (já saiu acima)
        if (Regex("^(?:o|a|os|as) ").containsMatchIn(alvo)) alvo = alvo.substringAfter(" ")
        if (alvo.isBlank() || alvo in naoLugar) return null
        return original(fala, alvo)
    }

    // Procura as mesmas palavras na frase original, para manter acentos e maiúsculas
    private fun original(fala: String, alvo: String): String {
        val tokens = fala.split(Regex("\\s+")).map { it.trim(',', '.', '!', '?', ';', ':') }.filter { Regras.normalizar(it).isNotBlank() }
        val norm = tokens.map { Regras.normalizar(it) }
        val alvoT = alvo.split(" ")
        for (i in 0..(norm.size - alvoT.size)) {
            if (norm.subList(i, i + alvoT.size) == alvoT) return tokens.subList(i, i + alvoT.size).joinToString(" ")
        }
        return alvo.split(" ").joinToString(" ") { p -> if (p in setOf("do", "da", "de", "dos", "das")) p else p.replaceFirstChar { it.uppercase() } }
    }

    fun urlPrevisao(lat: Double, lon: Double): String =
        "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,weather_code" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&timezone=America%2FFortaleza&forecast_days=3"

    fun urlCidade(nome: String): String =
        "https://geocoding-api.open-meteo.com/v1/search?name=" + URLEncoder.encode(nome, "UTF-8") + "&count=10&language=pt&format=json"

    // Código do tempo (padrão WMO) em português
    fun descricao(codigo: Int?): String = when (codigo) {
        0 -> "céu limpo"
        1 -> "poucas nuvens"
        2 -> "parcialmente nublado"
        3 -> "nublado"
        45, 48 -> "com neblina"
        51, 53, 55, 56, 57 -> "com garoa"
        61 -> "com chuva fraca"
        63 -> "com chuva moderada"
        65 -> "com chuva forte"
        66, 67 -> "com chuva gelada"
        71, 73, 75, 77, 85, 86 -> "com neve"
        80 -> "com pancadas de chuva fracas"
        81 -> "com pancadas de chuva"
        82 -> "com pancadas de chuva fortes"
        95 -> "com trovoadas"
        96, 99 -> "com trovoadas e granizo"
        else -> ""
    }

    private fun graus(x: Double) = Math.round(x).toString()

    fun frase(p: Pedido, d: Previsao): String {
        val i = when (p.dia) { Dia.AGORA, Dia.HOJE -> 0; Dia.AMANHA -> 1; Dia.DEPOIS -> 2 }
        if (i >= d.maxima.size || i >= d.minima.size) return "Não consegui a previsão para esse dia, senhor."
        val quando = when (p.dia) { Dia.AGORA, Dia.HOJE -> "hoje"; Dia.AMANHA -> "amanhã"; Dia.DEPOIS -> "depois de amanhã" }
        val chance = d.chanceChuva.getOrNull(i)?.takeIf { it >= 0 } // -1 = sem dado
        val desc = descricao(d.codigo.getOrNull(i))
        val faixa = "máxima de ${graus(d.maxima[i])} e mínima de ${graus(d.minima[i])} graus"

        // "Vai chover?": a resposta vem primeiro
        if (p.chuva && chance != null) {
            val inicio = when {
                chance >= 60 -> "Sim, deve chover $quando em ${d.lugar}: $chance por cento de chance."
                chance >= 30 -> "Pode chover $quando em ${d.lugar}: $chance por cento de chance."
                else -> "Não deve chover $quando em ${d.lugar}: só $chance por cento de chance."
            }
            return "$inicio Temperatura com $faixa."
        }
        val agora = if ((p.dia == Dia.AGORA || p.dia == Dia.HOJE) && d.agora != null) {
            val ceu = descricao(d.codigoAgora)
            "Agora em ${d.lugar} faz ${graus(d.agora)} graus" + (if (ceu.isNotBlank()) ", $ceu" else "") + ". "
        } else ""
        if (p.dia == Dia.AGORA) return agora.trim().ifBlank { "Não consegui a temperatura de agora, senhor." }
        val dia = if (agora.isNotBlank()) "Hoje, $faixa" else "${quando.replaceFirstChar { it.uppercase() }} em ${d.lugar}: $faixa"
        val ceuDia = if (desc.isNotBlank()) ", $desc" else ""
        val chuva = if (chance != null) ", e $chance por cento de chance de chuva" else ""
        return "$agora$dia$ceuDia$chuva."
    }
}
