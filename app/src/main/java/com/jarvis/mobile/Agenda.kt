package com.jarvis.mobile

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

// Agenda por voz: "o que tenho hoje?", "e amanhã?", "qual meu próximo compromisso?", "minha semana".
// Lê a agenda do próprio celular (Google Agenda). Kotlin puro (testado em AgendaTest.kt).
object Agenda {

    enum class Periodo { HOJE, AMANHA, DIA, SEMANA, PROXIMO }

    // dia = deslocamento a partir de hoje (0 = hoje, 1 = amanhã...), usado em DIA
    data class Pedido(val periodo: Periodo, val dia: Int = 0)

    data class Evento(val titulo: String, val inicio: Long, val fim: Long, val diaInteiro: Boolean, val local: String = "")

    private const val AGENDA = "(?:agenda|compromissos?|eventos?|reunioes|reuniao|programacao|agendamentos?)"
    private val diasSemana = listOf("domingo", "segunda", "terca", "quarta", "quinta", "sexta", "sabado")

    private val proximo = Regex("\\b(?:proximo|proxima) (?:compromisso|evento|reuniao|agendamento)\\b|\\bqual (?:e )?(?:o )?meu proximo\\b")
    private val consulta = listOf(
        Regex("\\bo que (?:eu )?tenho (?:pra|para|marcado|agendado)?\\s*(?:hoje|amanha|depois de amanha|essa semana|esta semana|na semana|n[ao] (?:segunda|terca|quarta|quinta|sexta|sabado|domingo)|(?:na |no )?(?:segunda|terca|quarta|quinta|sexta|sabado|domingo))\\b"),
        Regex("\\b$AGENDA (?:de|para|pra|da|do) (?:hoje|amanha|depois de amanha|semana|essa semana|esta semana|segunda|terca|quarta|quinta|sexta|sabado|domingo)\\b"),
        Regex("\\btenho (?:algum |alguma )?(?:compromisso|evento|reuniao|algo marcado|alguma coisa marcada|coisa marcada|algo agendado)\\b"),
        // A frase inteira tem que ser sobre a agenda ("o que é a agenda 2030?" vai para a IA)
        Regex("^(?:jarvis )?(?:qual (?:e )?|como (?:esta|ta) |le |leia |me (?:fala|diz|conta|mostra) |ve |veja |abre |consulta |confere )?(?:a |minha |meus |minhas |os |as )?(?:agenda|compromissos|eventos|reunioes|programacao)(?: (?:de |para |pra |da |do |na |no )?(?:hoje|amanha|depois de amanha|semana|essa semana|esta semana|segunda|terca|quarta|quinta|sexta|sabado|domingo))?$")
    )
    // "agenda uma reunião", "marca na agenda": criar fica com a IA (ação "lembrete"), não aqui
    // ("agenda de hoje" e "agenda" sozinha são consulta)
    private val criar = Regex("^(?:jarvis )?(?:pode )?(?:agenda|agende|agendar|marca|marque|marcar|cria|crie|criar|anota|anote|coloca|bota|poe|adiciona)\\b(?!$)(?! (?:de |da |do |para |pra |na |no )?(?:hoje|amanha|depois de amanha|semana|essa semana|esta semana|da semana)$)")

    fun entender(fala: String): Pedido? {
        val f = Regras.normalizar(fala)
        if (f.isBlank() || criar.containsMatchIn(f)) return null
        if (proximo.containsMatchIn(f)) return Pedido(Periodo.PROXIMO)
        if (consulta.none { it.containsMatchIn(f) }) return null
        return when {
            Regex("\\bdepois de amanha\\b").containsMatchIn(f) -> Pedido(Periodo.DIA, 2)
            Regex("\\bamanha\\b").containsMatchIn(f) -> Pedido(Periodo.AMANHA, 1)
            Regex("\\bsemana\\b").containsMatchIn(f) -> Pedido(Periodo.SEMANA)
            else -> {
                val ds = diasSemana.indexOfFirst { Regex("\\b$it\\b").containsMatchIn(f) }
                if (ds >= 0) Pedido(Periodo.DIA, -1 - ds) // resolvido com a data de hoje em diasAte()
                else Pedido(Periodo.HOJE)
            }
        }
    }

    // Quantos dias até o dia da semana pedido (hoje conta como 0; "sexta" numa sexta = hoje)
    fun diasAte(diaSemana: Int, hoje: Calendar): Int {
        val atual = hoje.get(Calendar.DAY_OF_WEEK) - 1 // 0 = domingo
        return (diaSemana - atual + 7) % 7
    }

    // Janela de busca [início, fim) em milissegundos
    fun janela(p: Pedido, agora: Long, fuso: TimeZone): Pair<Long, Long> {
        val c = Calendar.getInstance(fuso, Locale("pt", "BR")).apply { timeInMillis = agora }
        fun inicioDoDia(desloc: Int): Long = (c.clone() as Calendar).apply {
            add(Calendar.DAY_OF_MONTH, desloc)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return when (p.periodo) {
            Periodo.HOJE -> agora to inicioDoDia(1)
            Periodo.AMANHA -> inicioDoDia(1) to inicioDoDia(2)
            Periodo.DIA -> {
                val d = if (p.dia < 0) diasAte(-1 - p.dia, c) else p.dia
                if (d == 0) agora to inicioDoDia(1) else inicioDoDia(d) to inicioDoDia(d + 1)
            }
            Periodo.SEMANA -> agora to inicioDoDia(7)
            Periodo.PROXIMO -> agora to inicioDoDia(31)
        }
    }

    private val ptBR = Locale("pt", "BR")

    // "às 9 horas", "à 1 hora", "às 15:30", "ao meio-dia", "à meia-noite"
    fun hora(ms: Long, fuso: TimeZone): String {
        val c = Calendar.getInstance(fuso, ptBR).apply { timeInMillis = ms }
        val h = c.get(Calendar.HOUR_OF_DAY)
        val m = c.get(Calendar.MINUTE)
        return when {
            h == 12 && m == 0 -> "ao meio-dia"
            h == 0 && m == 0 -> "à meia-noite"
            m == 0 -> if (h == 1) "à 1 hora" else "às $h horas"
            else -> String.format(ptBR, "%s %d:%02d", if (h == 1) "à" else "às", h, m)
        }
    }

    // "hoje", "amanhã", "depois de amanhã" ou "na sexta, dia 12"
    fun quando(ms: Long, agora: Long, fuso: TimeZone): String {
        val hoje = Calendar.getInstance(fuso, ptBR).apply { timeInMillis = agora }
        val dia = Calendar.getInstance(fuso, ptBR).apply { timeInMillis = ms }
        val diff = diasEntre(hoje, dia)
        return when (diff) {
            0 -> "hoje"
            1 -> "amanhã"
            2 -> "depois de amanhã"
            else -> {
                val nomes = listOf("no domingo", "na segunda", "na terça", "na quarta", "na quinta", "na sexta", "no sábado")
                nomes[dia.get(Calendar.DAY_OF_WEEK) - 1] + ", dia " + dia.get(Calendar.DAY_OF_MONTH)
            }
        }
    }

    private fun diasEntre(a: Calendar, b: Calendar): Int {
        fun zero(c: Calendar) = (c.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return Math.round((zero(b) - zero(a)) / 86_400_000.0).toInt()
    }

    private fun item(e: Evento, fuso: TimeZone): String {
        val titulo = e.titulo.ifBlank { "compromisso sem nome" }
        val onde = if (e.local.isNotBlank()) ", em ${e.local}" else ""
        return if (e.diaInteiro) "o dia todo, $titulo$onde" else "${hora(e.inicio, fuso)}, $titulo$onde"
    }

    private const val MAX_LIDOS = 6

    fun frase(p: Pedido, eventos: List<Evento>, agora: Long, fuso: TimeZone): String {
        val lista = eventos.sortedWith(compareBy({ !it.diaInteiro }, { it.inicio }))
        if (p.periodo == Periodo.PROXIMO) {
            val e = eventos.filter { !it.diaInteiro || it.fim > agora }.minByOrNull { it.inicio }
                ?: return "O senhor não tem compromissos nos próximos 30 dias."
            val dia = quando(e.inicio, agora, fuso)
            val titulo = e.titulo.ifBlank { "um compromisso sem nome" }
            val onde = if (e.local.isNotBlank()) ", em ${e.local}" else ""
            return if (e.diaInteiro) "Seu próximo compromisso é $titulo, $dia, o dia todo$onde."
            else "Seu próximo compromisso é $titulo, $dia ${hora(e.inicio, fuso)}$onde."
        }
        val (inicio, _) = janela(p, agora, fuso)
        val quandoTxt = when (p.periodo) {
            Periodo.HOJE -> "hoje"
            Periodo.SEMANA -> "nos próximos 7 dias"
            else -> quando(inicio, agora, fuso)
        }
        if (lista.isEmpty()) {
            return if (p.periodo == Periodo.HOJE) "O senhor não tem mais compromissos hoje."
            else "O senhor não tem compromissos $quandoTxt."
        }
        val qtd = if (lista.size == 1) "1 compromisso" else "${lista.size} compromissos"
        val partes = if (p.periodo == Periodo.SEMANA) {
            // Semana: diz o dia de cada um
            lista.sortedBy { it.inicio }.take(MAX_LIDOS).map { e ->
                val d = quando(e.inicio, agora, fuso)
                if (e.diaInteiro) "$d, ${e.titulo.ifBlank { "compromisso sem nome" }}" else "$d ${item(e, fuso)}"
            }
        } else lista.take(MAX_LIDOS).map { item(it, fuso) }
        val resto = lista.size - MAX_LIDOS
        val fim = if (resto > 0) "; e mais $resto." else "."
        val abertura = when (p.periodo) {
            Periodo.HOJE -> "Hoje o senhor ainda tem $qtd"
            Periodo.SEMANA -> "Nos próximos 7 dias o senhor tem $qtd"
            else -> "${quandoTxt.replaceFirstChar { it.uppercase() }} o senhor tem $qtd"
        }
        return "$abertura: " + partes.joinToString("; ") + fim
    }
}
