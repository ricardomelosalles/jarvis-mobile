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

    // internacional = o número já vem completo do WhatsApp (país + DDD), não mexer
    private data class Contato(val nome: String, val numero: String, val internacional: Boolean = false)

    init {
        Memoria.iniciar(context)
    }

    fun executar(acao: String, d: JSONObject): ResultadoAcao {
        val r = escolher(acao, d)
        val sensivel = acao !in listOf("alarme", "timer", "cancelar_alarme")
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
        "cancelar_alarme" -> cancelarAlarme(d.optInt("hora", -1), d.optInt("minuto", 0))
        "timer" -> timer(d.optInt("segundos", 0), d.optString("rotulo"))
        "lembrete" -> lembrete(d.optString("titulo"), d.optString("inicio"))
        "abrir_app" -> if (Regras.normalizar(d.optString("nome")).contains("cronometro")) {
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
        val numero = if (c.internacional) c.numero else Regras.numeroWhatsapp(c.numero, dddPadrao)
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
        val numero = if (c.internacional) c.numero else Regras.numeroWhatsapp(c.numero, dddPadrao)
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

    // Pede ao relógio para desativar o alarme daquele horário (ou o que está tocando).
    // Se o relógio do celular não aceitar o pedido, abre a lista de alarmes.
    private fun cancelarAlarme(hora: Int, minuto: Int): ResultadoAcao {
        val temHora = hora in 0..23 && minuto in 0..59
        val texto = if (temHora) String.format(Locale("pt", "BR"), "%02d:%02d", hora, minuto) else ""
        val pedido = Intent(AlarmClock.ACTION_DISMISS_ALARM).apply {
            if (temHora) {
                putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, AlarmClock.ALARM_SEARCH_MODE_TIME)
                putExtra(AlarmClock.EXTRA_HOUR, hora)
                putExtra(AlarmClock.EXTRA_MINUTES, minuto)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return ResultadoAcao(
            fala = if (temHora) "Desativando o alarme das $texto, senhor." else "Desativando o alarme, senhor.",
            executar = {
                try {
                    context.startActivity(pedido)
                } catch (e: Exception) {
                    iniciar(Intent(AlarmClock.ACTION_SHOW_ALARMS))
                }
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

    // ---------- Lembrete: com a permissão da agenda, salva direto depois do "sim";
    // sem ela, abre a agenda já preenchida para o Ricardo salvar ----------

    private fun lembrete(titulo: String, inicio: String): ResultadoAcao {
        val quando = try {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).parse(inicio)
        } catch (e: Exception) { null } ?: return ResultadoAcao("Para quando é o lembrete?")
        val falaData = SimpleDateFormat("EEEE, d 'de' MMMM, 'às' HH:mm", Locale("pt", "BR")).format(quando)
        val nome = titulo.ifBlank { "Lembrete" }
        if (Calendario.podeEscrever(context)) {
            return ResultadoAcao(
                fala = "Posso salvar $nome na agenda para $falaData?",
                confirmarAntes = true,
                executar = {
                    val ok = Calendario.criar(context, nome, quando.time, quando.time + 30 * 60 * 1000L)
                    android.widget.Toast.makeText(
                        context,
                        if (ok) "JARVIS: $nome salvo na agenda" else "JARVIS: não consegui salvar na agenda",
                        android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            )
        }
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
        val alvo = Regras.normalizar(nome)
        val apps = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
        var melhor: Pair<String, String>? = null
        var melhorPontos = 0
        for (app in apps) {
            val rotulo = app.loadLabel(pm).toString()
            val pontos = pontuar(Regras.normalizar(rotulo), alvo)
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

    // Procura o contato aceitando pequenas diferenças de grafia e de pronúncia (regras em Regras.kt)
    private fun buscarContato(nome: String, whatsapp: Boolean = false): Contato? {
        val digitos = nome.filter { it.isDigit() }
        if (digitos.length >= 8) return Contato(nome, digitos)
        if (Regras.normalizar(nome).isBlank()) return null
        val agenda = contatosTelefone()
        // No WhatsApp, procura primeiro entre quem tem WhatsApp; se não achar, na agenda toda
        if (whatsapp) melhorContato(contatosWhatsapp(), nome)?.let { return it }
        return melhorContato(agenda, nome)
    }

    private fun melhorContato(lista: List<Contato>, falado: String): Contato? =
        Regras.escolherContato(lista.map { it.nome }, falado)?.let { lista[it] }

    // Contatos da agenda com telefone (prefere o celular quando há mais de um número)
    private fun contatosTelefone(): List<Contato> {
        val porNome = LinkedHashMap<String, Contato>()
        val celulares = HashSet<String>()
        val numeros = mutableListOf<String>()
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
                numeros.add(numero)
                if (!porNome.containsKey(n) || (celular && n !in celulares)) {
                    porNome[n] = Contato(n, numero)
                    if (celular) celulares.add(n)
                }
            }
        }
        dddPadrao = Regras.dddMaisComum(numeros)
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
                if (numero.length >= 10 && lista.none { c -> c.nome == n }) lista.add(Contato(n, numero, internacional = true))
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
