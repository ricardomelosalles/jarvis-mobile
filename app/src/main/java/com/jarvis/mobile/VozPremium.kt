package com.jarvis.mobile

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import java.io.File

// Voz neural da Microsoft (Azure), gerada pela função do Supabase.
// Frases já faladas ficam guardadas no celular e saem na hora. Se algo falhar, o JARVIS usa a voz do celular.
object VozPremium {
    // Vozes masculinas, na ordem do comando "muda a voz" (Humberto é a escolhida do Ricardo)
    val vozes = listOf("Humberto", "Antonio", "Macerio")

    fun nomeCompleto(voz: String) = if (voz == "Macerio") "pt-BR-MacerioMultilingualNeural" else "pt-BR-${voz}Neural"

    // Chamado quando o JARVIS inicia.
    // Sempre: apaga a trava de 24 h ("a voz nova não existe"), para tentar de novo depois de um ajuste no servidor.
    // Uma única vez: a voz da Microsoft (Humberto) vira a voz do JARVIS. Antes a voz nova era a do Google,
    // que nunca chegou a funcionar e deixou o JARVIS na voz do celular.
    fun usarHumbertoUmaVez(context: Context) {
        val prefs = context.getSharedPreferences("jarvis", Context.MODE_PRIVATE)
        prefs.edit().remove("premium_fora_desde").apply()
        indisponivel = false
        if (prefs.getBoolean("voz_azure", false)) return
        prefs.edit().putBoolean("voz_azure", true).putString("voz_premium", vozes.first())
            .remove("premium_fora_desde").apply()
        indisponivel = false
    }

    // O servidor avisou que a voz não está configurada: não tenta de novo até o JARVIS reiniciar
    @Volatile var indisponivel = false

    // Sem internet (ou o servidor demorou): por 1 minuto só usa frases já guardadas no celular
    @Volatile private var semRedeAte = 0L

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var geracao = 0 // cada fala nova invalida a anterior

    // Fala o texto. aoTerminar(true) = falou; aoTerminar(false) = não deu (use a voz do celular)
    fun falar(
        context: Context,
        texto: String,
        voz: String,
        audioPronto: String?,
        viaFone: Boolean,
        aoTerminar: (Boolean) -> Unit
    ) {
        parar()
        val minha = ++geracao
        val arquivo = arquivoDoCache(context, voz, texto)
        if (audioPronto != null) {
            if (salvar(arquivo, audioPronto)) tocar(arquivo, viaFone, minha, aoTerminar) else aoTerminar(false)
            return
        }
        if (arquivo.exists() && arquivo.length() > 0) {
            tocar(arquivo, viaFone, minha, aoTerminar)
            return
        }
        if (indisponivel || SystemClock.elapsedRealtime() < semRedeAte) {
            aoTerminar(false)
            return
        }
        Thread {
            val ok = baixar(arquivo, texto, voz)
            main.post {
                if (minha != geracao) return@post // já veio outra fala
                if (ok) tocar(arquivo, viaFone, minha, aoTerminar) else aoTerminar(false)
            }
        }.start()
    }

    // Deixa as frases fixas prontas no celular, para saírem sem esperar a internet
    fun aquecer(context: Context, voz: String, frases: List<String>) {
        if (indisponivel) return
        Thread {
            for (f in frases) {
                if (indisponivel) break
                val arquivo = arquivoDoCache(context, voz, f)
                if (!arquivo.exists() || arquivo.length() == 0L) baixar(arquivo, f, voz)
            }
        }.start()
    }

    fun parar() {
        geracao++
        val p = player ?: return
        player = null
        try { p.stop() } catch (e: Exception) {}
        try { p.release() } catch (e: Exception) {}
    }

    private fun baixar(arquivo: File, texto: String, voz: String): Boolean = try {
        val audio = IA.sintetizarAgora(texto, nomeCompleto(voz))
        salvar(arquivo, audio)
    } catch (e: IA.ErroVoz) {
        if (e.naoConfigurada) indisponivel = true
        // Limite do dia atingido: usa a voz do celular e só tenta de novo daqui a 30 minutos
        if (e.message == "limite_voz") semRedeAte = SystemClock.elapsedRealtime() + 30 * 60_000L
        false
    } catch (e: Exception) {
        semRedeAte = SystemClock.elapsedRealtime() + 60_000L
        false
    }

    private fun salvar(arquivo: File, base64: String): Boolean = try {
        arquivo.parentFile?.mkdirs()
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        val temp = File(arquivo.path + ".tmp")
        temp.writeBytes(bytes)
        temp.renameTo(arquivo) && bytes.isNotEmpty()
    } catch (e: Exception) {
        false
    }

    // Um arquivo por voz + frase. Respostas longas da IA também passam por aqui e são limpas de vez em quando.
    private fun arquivoDoCache(context: Context, voz: String, texto: String): File {
        val pasta = File(context.cacheDir, "voz")
        val arquivos = pasta.listFiles()
        if (arquivos != null && arquivos.size > 400) arquivos.forEach { it.delete() }
        val chave = Integer.toHexString(texto.trim().hashCode()) + "_" + texto.trim().length
        return File(pasta, "${voz}_$chave.mp3")
    }

    private fun tocar(arquivo: File, viaFone: Boolean, minha: Int, aoTerminar: (Boolean) -> Unit) {
        if (minha != geracao) return
        val mp = MediaPlayer()
        var terminou = false
        var guarda: Runnable? = null
        val fim: (Boolean) -> Unit = { ok ->
            if (!terminou) {
                terminou = true
                guarda?.let { main.removeCallbacks(it) }
                if (player === mp) player = null
                try { mp.release() } catch (e: Exception) {}
                aoTerminar(ok)
            }
        }
        try {
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(if (viaFone) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(arquivo.absolutePath)
            mp.setOnCompletionListener { main.post { fim(true) } }
            mp.setOnErrorListener { _, _, _ -> main.post { fim(false) }; true }
            mp.prepare()
            player = mp
            mp.start()
            // Garantia: se o aviso de "terminei" não vier, segue mesmo assim
            val r = Runnable { fim(true) }
            guarda = r
            main.postDelayed(r, mp.duration.coerceAtLeast(0) + 2500L)
        } catch (e: Exception) {
            arquivo.delete()
            fim(false)
        }
    }
}
