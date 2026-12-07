package com.jarvis.mobile

// Corrida no Pista por voz: entende "começa / pausa / continua / encerra a corrida"
// e decide quando avisar cada quilômetro. Kotlin puro (testado em CorridaTest.kt).
object Corrida {

    enum class Acao { INICIAR, PAUSAR, CONTINUAR, ENCERRAR }

    private const val OBJETO = "(?:(?:a|o|minha|meu|essa|esse) )?(?:corrida|treino)(?: (?:no|do) pista)?"
    private const val FIM = "(?: (?:por favor|agora|ai))?$"
    private const val INICIO = "^(?:jarvis )?(?:pode |por favor |vamos |bora )?"

    private val comandos = listOf(
        Acao.INICIAR to Regex("$INICIO(?:comeca|comecar|comece|inicia|iniciar|inicie|liga|ligar|ligue|start) $OBJETO$FIM"),
        Acao.INICIAR to Regex("$INICIO(?:comeca|comecar|comece|inicia|iniciar|inicie) a correr$FIM"),
        Acao.INICIAR to Regex("^(?:jarvis )?(?:vamos|bora) correr$FIM"),
        Acao.PAUSAR to Regex("$INICIO(?:pausa|pausar|pause|pausa ai) $OBJETO$FIM"),
        Acao.PAUSAR to Regex("$INICIO(?:da|de|dar) uma pausa (?:na|no) (?:corrida|treino)$FIM"),
        Acao.CONTINUAR to Regex("$INICIO(?:continua|continuar|continue|retoma|retomar|retome|despausa|despausar|volta|voltar) $OBJETO$FIM"),
        Acao.CONTINUAR to Regex("$INICIO(?:volta|voltar|continua|continuar) a correr$FIM"),
        Acao.ENCERRAR to Regex("$INICIO(?:encerra|encerrar|encerre|termina|terminar|termine|finaliza|finalizar|finalize|para|parar|pare|acaba|acabar|salva|salvar|salve) $OBJETO$FIM"),
        Acao.ENCERRAR to Regex("^(?:jarvis )?(?:terminei|acabei|finalizei|encerrei) (?:a corrida|o treino|de correr)$FIM")
    )

    fun entender(fala: String): Acao? {
        val f = Regras.normalizar(fala)
        return comandos.firstOrNull { it.second.matches(f) }?.first
    }

    // "2 quilômetros em 12 minutos e 30 segundos. Último quilômetro em 6 minutos e 5 segundos."
    fun avisoKm(km: Int, kmTempo: Double, ultimoKm: Double): String {
        val qtd = if (km == 1) "1 quilômetro" else "$km quilômetros"
        val total = if (km > 1) " em ${Regras.tempoPista(kmTempo)}" else ""
        return "$qtd$total. Último quilômetro em ${Regras.tempoPista(ultimoKm)}."
    }

    // O que falar depois do comando, conforme a resposta do Pista (resultado null = Pista não respondeu)
    fun resposta(acao: Acao, resultado: String?, estado: String?): String {
        if (resultado == null) return "Não consegui falar com o Pista, senhor. Ele está aberto?"
        if (resultado == "erro") return "O Pista não conseguiu fazer isso, senhor."
        val semCorrida = "Não tem corrida em andamento no Pista, senhor."
        return when (acao) {
            Acao.INICIAR -> when (resultado) {
                "iniciando" -> "Iniciando a corrida no Pista, senhor."
                "ja" -> if (estado == "paused") "A corrida está pausada, senhor. Diga: continua a corrida."
                    else "Já tem uma corrida em andamento, senhor."
                else -> PRECISA_ATUALIZAR
            }
            Acao.PAUSAR -> when (resultado) {
                "ok" -> "Corrida pausada, senhor."
                "ja" -> if (estado == "idle") semCorrida else "A corrida já está pausada, senhor."
                else -> PRECISA_ATUALIZAR
            }
            Acao.CONTINUAR -> when (resultado) {
                "ok" -> "Corrida retomada, senhor."
                "ja" -> if (estado == "idle") "$semCorrida Diga: começa a corrida." else "A corrida já está em andamento, senhor."
                else -> PRECISA_ATUALIZAR
            }
            Acao.ENCERRAR -> when (resultado) {
                "salva" -> "Corrida salva no Pista, senhor."
                "curta" -> "A corrida tem menos de 100 metros, senhor. Não dá para salvar."
                "nada" -> semCorrida
                else -> PRECISA_ATUALIZAR
            }
        }
    }

    const val PRECISA_ATUALIZAR = "O Pista ainda não aceita comandos de voz, senhor. Ele precisa ser atualizado."

    // "Encerro e salvo a corrida de 5,27 quilômetros em 32 minutos e 15 segundos?"
    fun perguntaEncerrar(metros: Double, segundos: Double): String =
        "Encerro e salvo a corrida de ${Regras.kmPista(metros)} quilômetros em ${Regras.tempoPista(segundos)}?"

    // Acompanha a corrida (o JARVIS pergunta ao Pista a cada 10 s) e diz quando falar um quilômetro novo.
    // Na primeira leitura de uma corrida só anota onde ela está: nunca repete um quilômetro antigo.
    class Monitor {
        private var ultimoKm = -1

        val acompanhando get() = ultimoKm >= 0

        // estado = "running", "paused", "idle" ou null (Pista fechado / sem resposta)
        fun ler(estado: String?, km: Int, kmTempo: Double, ultimoKmSeg: Double, voz: Boolean): String? {
            if (estado != "running" && estado != "paused") {
                if (estado == "idle") ultimoKm = -1
                return null
            }
            if (ultimoKm < 0 || km < ultimoKm) {
                ultimoKm = km
                return null
            }
            if (km == ultimoKm) return null
            ultimoKm = km
            return if (voz && km > 0) avisoKm(km, kmTempo, ultimoKmSeg) else null
        }

        // O JARVIS acabou de iniciar a corrida: o primeiro quilômetro já deve ser avisado
        fun comecou() {
            ultimoKm = 0
        }
    }
}
