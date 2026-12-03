package com.jarvis.mobile

import android.os.SystemClock

// Cronômetro do próprio JARVIS: funciona com a tela bloqueada e responde por voz
object Cronometro {
    private var inicio = 0L
    private var acumulado = 0L
    private var rodando = false

    private fun decorrido(): Long =
        acumulado + if (rodando) SystemClock.elapsedRealtime() - inicio else 0L

    fun comando(operacao: String): String = when (operacao) {
        "iniciar" -> {
            if (rodando) {
                "O cronômetro já está rodando: ${falar(decorrido())}."
            } else {
                acumulado = 0L
                inicio = SystemClock.elapsedRealtime()
                rodando = true
                "Cronômetro iniciado."
            }
        }
        "pausar" -> {
            if (!rodando) {
                if (acumulado > 0) "O cronômetro já está pausado em ${falar(acumulado)}." else "O cronômetro não está rodando."
            } else {
                acumulado = decorrido()
                rodando = false
                "Cronômetro pausado em ${falar(acumulado)}."
            }
        }
        "continuar" -> {
            if (rodando) {
                "O cronômetro já está rodando."
            } else {
                inicio = SystemClock.elapsedRealtime()
                rodando = true
                "Cronômetro retomado."
            }
        }
        "zerar" -> {
            val total = decorrido()
            acumulado = 0L
            rodando = false
            if (total > 0) "Cronômetro zerado. O tempo foi ${falar(total)}." else "Cronômetro zerado."
        }
        else -> {
            val t = decorrido()
            when {
                t == 0L -> "O cronômetro não foi iniciado."
                rodando -> "Cronômetro em ${falar(t)}."
                else -> "Cronômetro pausado em ${falar(t)}."
            }
        }
    }

    private fun falar(ms: Long): String {
        val s = (ms / 1000).toInt()
        val h = s / 3600
        val m = s % 3600 / 60
        val seg = s % 60
        val p = mutableListOf<String>()
        if (h > 0) p.add(if (h == 1) "1 hora" else "$h horas")
        if (m > 0) p.add(if (m == 1) "1 minuto" else "$m minutos")
        if (seg > 0 || p.isEmpty()) p.add(if (seg == 1) "1 segundo" else "$seg segundos")
        return p.joinToString(" e ")
    }
}
