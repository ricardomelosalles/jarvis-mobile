package com.jarvis.mobile

// Música por voz: pausa, toca, próxima, anterior, volume e "toca <nome da música>".
// Funciona com o app que estiver tocando (Spotify, YouTube Music, rádio...). Kotlin puro (testado em MusicaTest.kt).
object Musica {

    sealed class Pedido {
        object Pausar : Pedido()
        object Tocar : Pedido()
        object Proxima : Pedido()
        object Anterior : Pedido()
        object Aumentar : Pedido()
        object Diminuir : Pedido()
        data class Volume(val porcento: Int) : Pedido()   // 0 a 100
        data class Buscar(val oQue: String) : Pedido()     // "toca Legião Urbana"
        data class TocarNoApp(val app: String) : Pedido()  // "toca música no XPlayer": abre o app e dá play
    }

    private const val SOM = "(?:(?:a|o|essa|esse|uma|um) )?(?:musica|som|spotify|youtube|radio|cancao|playlist)"
    private const val INI = "^(?:jarvis )?(?:pode |por favor )?"
    private const val FIM = "(?: (?:por favor|ai|agora))?$"

    private val pausar = Regex("$INI(?:(?:pausa|pausar|pause|para|parar|pare|desliga|silencia) $SOM|pausa|pause)$FIM")
    private val tocar = Regex(
        "$INI(?:(?:toca|tocar|toque|continua|continuar|continue|volta|voltar|solta|despausa|retoma|retomar|liga|ligar|play|bota|poe|coloca) $SOM|continua|continue|play|despausa|volta a tocar|pode tocar)$FIM"
    )
    private val proxima = Regex(
        "$INI(?:(?:proxima|proximo)(?: musica| faixa)?|(?:pula|pular|passa|passar|avanca|avancar|troca|trocar)(?: (?:a|essa|de))?(?: musica| faixa)?|outra musica)$FIM"
    )
    private val anterior = Regex("$INI(?:(?:musica|faixa) anterior|anterior|volta (?:uma|a) (?:musica|faixa) anterior|volta uma (?:musica|faixa)|musica passada)$FIM")
    private val aumentar = Regex("$INI(?:(?:aumenta|aumentar|aumente|sobe|subir|suba) (?:o )?(?:volume|som)(?: um pouco)?|mais alto|(?:o )?volume mais alto)$FIM")
    private val diminuir = Regex("$INI(?:(?:abaixa|abaixar|abaixe|baixa|baixar|diminui|diminuir|diminua|desce|descer) (?:o )?(?:volume|som)(?: um pouco)?|mais baixo|(?:o )?volume mais baixo)$FIM")
    private val volumeMax = Regex("$INI(?:(?:coloca|poe|bota|deixa) )?(?:o )?volume (?:no|ao|em|no volume) (?:maximo|talo|cem por cento|100 por cento)$FIM")
    private val volumeMetade = Regex("$INI(?:(?:coloca|poe|bota|deixa) )?(?:o )?volume (?:na|em|pela) metade$FIM")
    private val volumeNumero = Regex("$INI(?:(?:coloca|poe|bota|deixa|muda) )?(?:o )?volume (?:no |em |para |pra )?(\\d{1,3})(?: por cento)?$FIM")
    // "toca Legião Urbana" / "coloca uma música do Zé Ramalho" ("coloca" só com a palavra música: "coloca um timer" não é música)
    private val buscar = Regex(
        "$INI(?:(?:toca|tocar|toque) (?:(?:a |uma )?(?:musica|cancao) )?|(?:bota|poe|coloca|botar|por|colocar) (?:a |uma )?(?:musica|cancao) )(?:(?:de|do|da|dos|das) )?(.+)$"
    )

    // "toca música no XPlayer", "coloca uma música no XPlayer", "abre o XPlayer e toca"
    private val noApp = Regex(
        "$INI(?:(?:toca|tocar|toque|bota|poe|coloca)(?: (?:a |uma |o )?(?:musica|som|cancao|playlist))? (?:no|na|pelo|pela) ([a-z0-9]+(?: [a-z0-9]+)?)" +
            "|(?:abre|abra|abrir) (?:o |a )?([a-z0-9]+(?: [a-z0-9]+)?) e (?:toca|toque|tocar|da play|coloca (?:uma )?musica)(?: (?:a |uma )?musica)?)$FIM"
    )
    private val naoApp = setOf("alarme", "despertador", "telefone", "celular", "fone", "carro", "radio do carro")

    // Palavras que, sozinhas depois de "toca", não são nome de música
    private val naoBusca = setOf("musica", "a musica", "uma musica", "som", "o som", "alguma coisa", "algo")

    fun entender(fala: String): Pedido? {
        // Mantém o "%" de "volume em 50%"
        val f = Regras.normalizar(fala.replace("%", " por cento"))
        if (f.isBlank()) return null
        Regras.numerosPorExtenso(f).let { n ->
            volumeNumero.matchEntire(n)?.let { m ->
                val v = m.groupValues[1].toInt()
                // "volume 7" = escala de 0 a 10; "volume 70" = por cento
                return Pedido.Volume(if (v <= 10 && !n.contains("por cento")) v * 10 else v.coerceIn(0, 100))
            }
        }
        noApp.matchEntire(f)?.let { m ->
            val app = m.groupValues[1].ifBlank { m.groupValues[2] }.trim()
            if (app.isNotBlank() && app !in naoApp) return Pedido.TocarNoApp(app)
        }
        return when {
            pausar.matches(f) -> Pedido.Pausar
            // "volta uma música" é a anterior, não "volta a tocar"
            anterior.matches(f) -> Pedido.Anterior
            proxima.matches(f) -> Pedido.Proxima
            tocar.matches(f) -> Pedido.Tocar
            aumentar.matches(f) -> Pedido.Aumentar
            diminuir.matches(f) -> Pedido.Diminuir
            volumeMax.matches(f) -> Pedido.Volume(100)
            volumeMetade.matches(f) -> Pedido.Volume(50)
            else -> buscarMusica(fala, f)
        }
    }

    // "toca Legião Urbana" -> busca "Legião Urbana" (com os acentos, como foi falado)
    private fun buscarMusica(fala: String, f: String): Pedido? {
        val m = buscar.matchEntire(f) ?: return null
        val alvo = m.groupValues[1].trim()
        if (alvo in naoBusca || alvo.isBlank()) return null
        // Coisas que não são música: "toca o alarme", "toca o telefone"
        if (Regex("^(?:o |a |um |uma |no |na )?(?:alarme|despertador|telefone|celular|campainha|sino|timer|fone|carro)\\b").containsMatchIn(alvo)) return null
        val original = fala.trim().trimEnd('.', '!', '?')
        val palavras = alvo.split(" ").size
        val pedaco = original.split(Regex("\\s+")).takeLast(palavras).joinToString(" ")
        return Pedido.Buscar(if (Regras.normalizar(pedaco) == alvo) pedaco else alvo)
    }

    // Volume do celular (0..max) <-> por cento
    fun nivel(porcento: Int, maximo: Int): Int = Math.round(porcento.coerceIn(0, 100) * maximo / 100f)
    fun porcento(nivel: Int, maximo: Int): Int = if (maximo <= 0) 0 else Math.round(nivel * 100f / maximo)

    // Sobe ou desce mais ou menos 15% por pedido
    fun passo(nivel: Int, maximo: Int, subir: Boolean): Int {
        val p = maxOf(1, Math.round(maximo * 0.15f))
        return (if (subir) nivel + p else nivel - p).coerceIn(0, maximo)
    }

    fun resposta(p: Pedido, volumeFinal: Int? = null): String = when (p) {
        is Pedido.Pausar -> "Música pausada, senhor."
        is Pedido.Tocar -> "Tocando, senhor."
        is Pedido.Proxima -> "Próxima música."
        is Pedido.Anterior -> "Música anterior."
        is Pedido.Buscar -> "Procurando ${p.oQue}."
        is Pedido.TocarNoApp -> "Abrindo o ${p.app} e tocando."
        is Pedido.Aumentar, is Pedido.Diminuir, is Pedido.Volume ->
            if (volumeFinal == 100) "Volume no máximo, senhor."
            else if (volumeFinal == 0) "Volume zerado, senhor."
            else "Volume em ${volumeFinal ?: 0} por cento."
    }
}
