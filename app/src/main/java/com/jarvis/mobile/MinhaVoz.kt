package com.jarvis.mobile

import kotlin.math.sqrt

// Reconhecer só a voz do Ricardo.
// A cada "Jarvis" o reconhecedor (Vosk) devolve uma "impressão da voz": 128 números que mudam
// pouco para a mesma pessoa e bastante para outra. No cadastro guardamos a média de 8 amostras;
// depois cada "Jarvis" é comparado com essa média (nota de 0 a 1). Abaixo do limite, ele recusa.
// Kotlin puro (sem Android): testado automaticamente em MinhaVozTest.kt.
object MinhaVoz {
    const val AMOSTRAS = 8          // quantos "Jarvis" no cadastro
    const val QUADROS_MIN = 30      // fala mínima para conferir (0,3 s)
    const val LIMITE_MIN = 0.35     // limite nunca fica mais frouxo que isto
    const val LIMITE_MAX = 0.85     // nem mais rígido que isto (senão recusa o próprio Ricardo)

    class Perfil(val media: DoubleArray, val limite: Double)

    data class Conferencia(val aceita: Boolean, val nota: Double?, val motivo: String?)

    fun normalizar(v: DoubleArray): DoubleArray {
        val n = sqrt(v.sumOf { it * it })
        return if (n == 0.0) v.copyOf() else DoubleArray(v.size) { v[it] / n }
    }

    // Semelhança entre duas vozes: 1 = idênticas, 0 = nada a ver
    fun nota(a: DoubleArray, b: DoubleArray): Double {
        if (a.size != b.size || a.isEmpty()) return 0.0
        val x = normalizar(a)
        val y = normalizar(b)
        return x.indices.sumOf { x[it] * y[it] }
    }

    private fun media(vs: List<DoubleArray>): DoubleArray {
        val t = vs.first().size
        val soma = DoubleArray(t)
        for (v in vs) {
            val n = normalizar(v)
            for (i in 0 until t) soma[i] += n[i]
        }
        return normalizar(soma)
    }

    // Monta o perfil com as amostras do cadastro. O limite sai das próprias amostras:
    // compara cada uma com a média das outras e fica um pouco abaixo da pior delas.
    fun criarPerfil(amostras: List<DoubleArray>): Perfil? {
        val validas = amostras.filter { it.isNotEmpty() }
        if (validas.size < 5 || validas.any { it.size != validas[0].size }) return null
        val notas = validas.indices.map { i -> nota(validas[i], media(validas.filterIndexed { j, _ -> j != i })) }
        val m = notas.average()
        val desvio = sqrt(notas.sumOf { (it - m) * (it - m) } / notas.size)
        val limite = minOf(m - 3 * desvio, notas.min() - 0.1).coerceIn(LIMITE_MIN, LIMITE_MAX)
        return Perfil(media(validas), limite)
    }

    // perfil = null: cadastro não feito ou desligado, aceita qualquer voz
    fun conferir(perfil: Perfil?, vetor: DoubleArray?, quadros: Int): Conferencia {
        if (perfil == null) return Conferencia(true, null, null)
        if (vetor == null || vetor.size != perfil.media.size) return Conferencia(false, null, "não deu para conferir a voz")
        if (quadros < QUADROS_MIN) return Conferencia(false, null, "fala curta demais para conferir a voz")
        val n = nota(vetor, perfil.media)
        return if (n >= perfil.limite) Conferencia(true, n, null)
        else Conferencia(false, n, "voz diferente da cadastrada")
    }

    // Para o Registro: " | voz 0,62 (limite 0,45)"
    fun textoRegistro(c: Conferencia, perfil: Perfil?): String {
        if (perfil == null) return ""
        val n = c.nota ?: return " | voz não conferida"
        return String.format(java.util.Locale("pt", "BR"), " | voz %.2f (limite %.2f)", n, perfil.limite)
    }

    // A barra "Exigência" da tela: muda só o limite
    fun comLimite(p: Perfil, limite: Double) = Perfil(p.media, limite.coerceIn(0.2, 0.95))

    // Guardar nas preferências: "limite;v1,v2,..."
    fun salvar(p: Perfil): String = p.limite.toString() + ";" + p.media.joinToString(",")

    fun ler(texto: String?): Perfil? {
        if (texto.isNullOrBlank()) return null
        val partes = texto.split(";")
        if (partes.size != 2) return null
        val limite = partes[0].toDoubleOrNull() ?: return null
        val v = partes[1].split(",").map { it.toDoubleOrNull() ?: return null }
        if (v.size < 10) return null
        return Perfil(v.toDoubleArray(), limite)
    }
}
