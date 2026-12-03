package com.jarvis.mobile

import android.Manifest
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Locale

// Resultado de uma ação: o que o JARVIS fala e o que ele faz depois de falar
data class ResultadoAcao(
    val fala: String,
    val executar: (() -> Unit)? = null,
    val confirmarAntes: Boolean = false,
    // Para áudio: o JARVIS grava depois de falar e devolve o arquivo aqui
    val gravar: ((File, Int) -> ResultadoAcao)? = null
)

class Acoes(private val context: Context) {

    private data class Contato(val nome: String, val numero: String)

    init {
        Memoria.iniciar(context)
    }

    fun executar(acao: String, d: JSONObject): ResultadoAcao {
        val r = escolher(acao, d)
        val sensivel = acao !in listOf("alarme", "timer")
        // Com a tela bloqueada, avisa que vai pedir a digital (a ligação avisa depois do "sim")
        return if (sensivel && r.executar != null && !r.confirmarAntes && telaBloqueada()) {
            r.copy(fala = r.fala + " Confirme com a digital.")
        } else r
    }

    private fun escolher(acao: String, d: JSONObject): ResultadoAcao = when (acao) {
        "ligar" -> ligar(d.optString("contato"))
        "whatsapp" -> whatsapp(d.optString("contato"), d.optString("mensagem"))
        "audio_whatsapp" -> audioWhatsapp(d.optString("contato"))
        "criar_nota" -> criarNota(d.optString("titulo"), d.optString("texto"))
        "alarme" -> alarme(d.optInt("hora", -1), d.optInt("minuto", 0), d.optString("rotulo"))
        "timer" -> timer(d.optInt("segundos", 0), d.optString("rotulo"))
        "lembrete" -> lembrete(d.optString("titulo"), d.optString("inicio"))
        "abrir_app" -> if (normalizar(d.optString("nome")).contains("cronometro")) {
            ResultadoAcao(Cronometro.comando("iniciar"))
        } else abrirApp(d.optString("nome"))
        "cronometro" -> ResultadoAcao(Cronometro.comando(d.optString("operacao", "consultar")))
        "lembrar" -> ResultadoAcao(Memoria.lembrar(d.optString("fato")))
        "esquecer" -> ResultadoAcao(Memoria.esquecer(d.optString("assunto")))
        "listar_memoria" -> ResultadoAcao(Memoria.listar())
        else -> ResultadoAcao("Ainda não sei fazer isso.")
    }

    // ---------- Ligar ----------

    private fun ligar(nome: String): ResultadoAcao {
        if (!temPermissao(Manifest.permission.CALL_PHONE) || !temPermissao(Manifest.permission.READ_CONTACTS)) {
            return ResultadoAcao("Preciso da permissão de contatos e de ligações. Abra o JARVIS, permita e me peça de novo.")
        }
        val c = buscarContato(nome) ?: return ResultadoAcao("Não encontrei $nome nos seus contatos.")
        return ResultadoAcao(
            fala = "Ligo para ${c.nome}?",
            confirmarAntes = true,
            executar = {
                abrir(Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(c.numero))))
            }
        )
    }

    // ---------- WhatsApp (abre a conversa com a mensagem pronta) ----------

    private fun whatsapp(nome: String, mensagem: String): ResultadoAcao {
        if (!temPermissao(Manifest.permission.READ_CONTACTS)) {
            return ResultadoAcao("Preciso da permissão de contatos. Abra o JARVIS, permita e me peça de novo.")
        }
        val c = buscarContato(nome, whatsapp = true)
            ?: return ResultadoAcao("Não encontrei $nome nos seus contatos. Tente falar o nome como está salvo na agenda.")
        val numero = numeroWhatsapp(c.numero)
        val uri = Uri.parse("https://wa.me/$numero?text=" + Uri.encode(mensagem))
        return ResultadoAcao(
            // Confirma o nome completo antes, para não mandar para a pessoa errada
            fala = "Mando no WhatsApp para ${c.nome}: $mensagem?",
            confirmarAntes = true,
            executar = {
                // Com o serviço ligado, o JARVIS toca em "Enviar" sozinho
                if (EnvioAutomatico.ativo(context)) EnvioAutomatico.armar(30)
                else android.widget.Toast.makeText(context, "Toque em Enviar. Ligue o envio automático do JARVIS para ele enviar sozinho.", android.widget.Toast.LENGTH_LONG).show()
                val intent = Intent(Intent.ACTION_VIEW, uri)
                if (instalado("com.whatsapp")) intent.setPackage("com.whatsapp")
                abrir(intent)
            }
        )
    }

    // ---------- Áudio no WhatsApp (grava, confirma e envia) ----------

    private fun audioWhatsapp(nome: String): ResultadoAcao {
        if (!temPermissao(Manifest.permission.READ_CONTACTS)) {
            return ResultadoAcao("Preciso da permissão de contatos. Abra o JARVIS, permita e me peça de novo.")
        }
        val c = buscarContato(nome, whatsapp = true)
            ?: return ResultadoAcao("Não encontrei $nome nos seus contatos. Tente falar o nome como está salvo na agenda.")
        val numero = numeroWhatsapp(c.numero)
        return ResultadoAcao(
            fala = "Pode falar o áudio para ${c.nome} depois do bip. Quando terminar, fique em silêncio.",
            gravar = { arquivo, segundos ->
                ResultadoAcao(
                    fala = "Gravei " + (if (segundos == 1) "1 segundo" else "$segundos segundos") + ". Mando o áudio para ${c.nome}?",
                    confirmarAntes = true,
                    executar = { enviarAudio(numero, arquivo) }
                )
            }
        )
    }

    private fun enviarAudio(numero: String, arquivo: File) {
        val uri = try {
            FileProvider.getUriForFile(context, context.packageName + ".arquivos", arquivo)
        } catch (e: Exception) {
            android.widget.Toast.makeText(context, "Não consegui preparar o áudio.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = if (arquivo.name.endsWith(".ogg")) "audio/ogg" else "audio/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra("jid", "$numero@s.whatsapp.net")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            setPackage("com.whatsapp")
        }
        if (EnvioAutomatico.ativo(context)) EnvioAutomatico.armar(30)
        else android.widget.Toast.makeText(context, "Toque em Enviar. Ligue o envio automático do JARVIS para ele enviar sozinho.", android.widget.Toast.LENGTH_LONG).show()
        abrir(intent)
    }

    // ---------- Nota ditada (vai para o Google Keep ou outro app) ----------

    private fun criarNota(titulo: String, texto: String): ResultadoAcao {
        if (texto.isBlank()) return ResultadoAcao("O que você quer que eu escreva?")
        return ResultadoAcao(
            fala = "Pronto, abrindo a nota.",
            executar = {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, texto)
                    if (titulo.isNotBlank()) {
                        putExtra(Intent.EXTRA_SUBJECT, titulo)
                        putExtra(Intent.EXTRA_TITLE, titulo)
                    }
                }
                if (instalado("com.google.android.keep")) {
                    intent.setPackage("com.google.android.keep")
                    abrir(intent)
                } else {
                    abrir(Intent.createChooser(intent, "Salvar nota em"))
                }
            }
        )
    }

    // ---------- Alarme e timer ----------

    private fun alarme(hora: Int, minuto: Int, rotulo: String): ResultadoAcao {
        if (hora !in 0..23) return ResultadoAcao("Para que horas é o alarme?")
        val texto = String.format(Locale("pt", "BR"), "%02d:%02d", hora, minuto)
        return ResultadoAcao(
            fala = "Alarme marcado para $texto.",
            executar = {
                abrir(Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hora)
                    putExtra(AlarmClock.EXTRA_MINUTES, minuto)
                    if (rotulo.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, rotulo)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }, sensivel = false)
            }
        )
    }

    private fun timer(segundos: Int, rotulo: String): ResultadoAcao {
        if (segundos <= 0) return ResultadoAcao("De quanto tempo é o timer?")
        val min = segundos / 60
        val seg = segundos % 60
        val texto = when {
            min > 0 && seg > 0 -> "$min minutos e $seg segundos"
            min > 0 -> if (min == 1) "1 minuto" else "$min minutos"
            else -> "$seg segundos"
        }
        return ResultadoAcao(
            fala = "Timer de $texto iniciado.",
            executar = {
                abrir(Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, segundos)
                    if (rotulo.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, rotulo)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }, sensivel = false)
            }
        )
    }

    // ---------- Lembrete (abre a agenda já preenchida) ----------

    private fun lembrete(titulo: String, inicio: String): ResultadoAcao {
        val quando = try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).parse(inicio)
        } catch (e: Exception) { null } ?: return ResultadoAcao("Para quando é o lembrete?")
        val falaData = SimpleDateFormat("EEEE, d 'de' MMMM, 'às' HH:mm", Locale("pt", "BR")).format(quando)
        return ResultadoAcao(
            fala = "Abrindo a agenda com o lembrete para $falaData. Confira e salve.",
            executar = {
                abrir(Intent(Intent.ACTION_INSERT).apply {
                    data = CalendarContract.Events.CONTENT_URI
                    putExtra(CalendarContract.Events.TITLE, titulo.ifBlank { "Lembrete" })
                    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, quando.time)
                    putExtra(CalendarContract.EXTRA_EVENT_END_TIME, quando.time + 30 * 60 * 1000L)
                })
            }
        )
    }

    // ---------- Abrir app pelo nome ----------

    private fun abrirApp(nome: String): ResultadoAcao {
        val pm = context.packageManager
        val alvo = normalizar(nome)
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
        var melhor: Pair<String, String>? = null
        var melhorPontos = 0
        for (app in apps) {
            val rotulo = app.loadLabel(pm).toString()
            val pontos = pontuar(normalizar(rotulo), alvo)
            if (pontos > melhorPontos) {
                melhorPontos = pontos
                melhor = rotulo to app.activityInfo.packageName
            }
        }
        val escolhido = melhor ?: return ResultadoAcao("Não encontrei o app $nome.")
        val intent = pm.getLaunchIntentForPackage(escolhido.second)
            ?: return ResultadoAcao("Não consegui abrir o ${escolhido.first}.")
        return ResultadoAcao(fala = "Abrindo o ${escolhido.first}.", executar = { abrir(intent) })
    }

    // ---------- Ajudantes ----------

    // Procura o contato aceitando pequenas diferenças de grafia e de pronúncia
    private fun buscarContato(nome: String, whatsapp: Boolean = false): Contato? {
        val digitos = nome.filter { it.isDigit() }
        if (digitos.length >= 8) return Contato(nome, digitos)
        val alvo = normalizar(nome)
        if (alvo.isBlank()) return null
        // No WhatsApp, procura primeiro entre quem tem WhatsApp; se não achar, na agenda toda
        if (whatsapp) melhorContato(contatosWhatsapp(), alvo)?.let { return it }
        return melhorContato(contatosTelefone(), alvo)
    }

    private fun melhorContato(lista: List<Contato>, alvo: String): Contato? {
        var melhor: Contato? = null
        var melhorPontos = 0.0
        for (c in lista) {
            val p = similaridade(c.nome, alvo)
            if (p > melhorPontos) {
                melhorPontos = p
                melhor = c
            }
        }
        return if (melhorPontos >= 0.72) melhor else null
    }

    // Contatos da agenda com telefone (prefere o celular quando há mais de um número)
    private fun contatosTelefone(): List<Contato> {
        val porNome = LinkedHashMap<String, Contato>()
        val celulares = HashSet<String>()
        val ddds = HashMap<String, Int>()
        val cursor = try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.TYPE
                ),
                null, null, null
            )
        } catch (e: Exception) { null }
        cursor?.use {
            while (it.moveToNext()) {
                val n = it.getString(0) ?: continue
                val numero = it.getString(1) ?: continue
                val celular = it.getInt(2) == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                semPais(numero)?.takeIf { d -> d.length >= 10 }?.let { d -> ddds[d.take(2)] = (ddds[d.take(2)] ?: 0) + 1 }
                if (!porNome.containsKey(n) || (celular && n !in celulares)) {
                    porNome[n] = Contato(n, numero)
                    if (celular) celulares.add(n)
                }
            }
        }
        dddPadrao = ddds.maxByOrNull { it.value }?.key ?: "84"
        return porNome.values.toList()
    }

    // Contatos que têm WhatsApp (o próprio WhatsApp registra na agenda, com o número completo)
    private fun contatosWhatsapp(): List<Contato> {
        val lista = mutableListOf<Contato>()
        val cursor = try {
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data.DISPLAY_NAME, ContactsContract.Data.DATA1),
                ContactsContract.Data.MIMETYPE + " = ?",
                arrayOf("vnd.android.cursor.item/vnd.com.whatsapp.profile"),
                null
            )
        } catch (e: Exception) { null }
        cursor?.use {
            while (it.moveToNext()) {
                val n = it.getString(0) ?: continue
                val jid = it.getString(1) ?: continue
                val numero = jid.substringBefore("@").filter { c -> c.isDigit() }
                if (numero.length >= 10 && lista.none { c -> c.nome == n }) lista.add(Contato(n, numero))
            }
        }
        return lista
    }

    private var dddPadrao = "84"

    private fun pontuar(nome: String, alvo: String): Int = when {
        nome == alvo -> 100
        nome.startsWith(alvo) -> 80
        nome.split(" ").any { it == alvo } -> 70
        nome.contains(alvo) -> 50
        alvo.contains(nome) && nome.length >= 3 -> 40
        else -> 0
    }

    // Número sem o código do país (55) e sem código de operadora; null se não for possível
    private fun semPais(numero: String): String? {
        var d = numero.filter { it.isDigit() }.trimStart('0')
        if (d.startsWith("55") && d.length >= 12) d = d.substring(2)
        else if (d.length >= 12) d = d.substring(2)
        return d.ifBlank { null }
    }

    private fun numeroWhatsapp(numero: String): String {
        val bruto = numero.filter { it.isDigit() }
        if (bruto.startsWith("55") && bruto.length >= 12) return bruto
        var d = semPais(numero) ?: return bruto
        if (d.length <= 9) d = dddPadrao + d
        return "55$d"
    }

    // 0 a 1: quanto o nome da agenda parece com o nome falado
    private fun similaridade(nomeAgenda: String, alvo: String): Double {
        val ignorar = setOf("do", "da", "de", "dos", "das", "e", "o", "a", "meu", "minha")
        val a = fonetica(normalizar(nomeAgenda)).split(" ").filter { it.isNotBlank() && it !in ignorar }
        val b = fonetica(alvo).split(" ").filter { it.isNotBlank() && it !in ignorar }
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        var soma = 0.0
        for (t in b) soma += a.maxOf { parecido(it, t) }
        var media = soma / b.size
        if (parecido(a.first(), b.first()) >= 0.85) media += 0.05
        return media.coerceAtMost(1.0)
    }

    private fun parecido(x: String, y: String): Double {
        if (x == y) return 1.0
        if (x.length >= 3 && y.length >= 3 && (x.startsWith(y) || y.startsWith(x))) return 0.9
        val d = distancia(x, y)
        return 1.0 - d.toDouble() / maxOf(x.length, y.length)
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

    // Aproxima a escrita do som em português: Thaís ~ Tais, Kelly ~ Keli, Luiz ~ Luis
    private fun fonetica(s: String): String {
        var t = s
        listOf(
            "ph" to "f", "th" to "t", "y" to "i", "w" to "v", "k" to "c", "qu" to "c",
            "ss" to "s", "sc" to "s", "z" to "s", "lh" to "li", "nh" to "ni",
            "ce" to "se", "ci" to "si", "ge" to "je", "gi" to "ji", "ch" to "x"
        ).forEach { (de, para) -> t = t.replace(de, para) }
        t = t.replace("h", "")
        return t.replace(Regex("(.)\\1+"), "$1")
    }

    private fun normalizar(s: String): String =
        Normalizer.normalize(s.lowercase(Locale("pt", "BR")), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun instalado(pacote: String): Boolean = try {
        context.packageManager.getPackageInfo(pacote, 0)
        true
    } catch (e: Exception) { false }

    private fun temPermissao(p: String) =
        ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    fun telaBloqueada(): Boolean =
        context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    // Ações sensíveis com a tela bloqueada pedem a digital antes
    private fun abrir(intent: Intent, sensivel: Boolean = true) {
        if (sensivel && telaBloqueada()) {
            Desbloqueio.acao = { iniciar(intent) }
            iniciar(Intent(context, DesbloqueioActivity::class.java))
        } else {
            iniciar(intent)
        }
    }

    private fun iniciar(intent: Intent) {
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            android.widget.Toast.makeText(context, "Não encontrei um app para isso.", android.widget.Toast.LENGTH_LONG).show()
        } catch (e: SecurityException) {
            android.widget.Toast.makeText(context, "Sem permissão para isso.", android.widget.Toast.LENGTH_LONG).show()
        }
    }
}
