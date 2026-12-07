package com.jarvis.mobile

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

// Recebe as notificações do WhatsApp e guarda as mensagens para o JARVIS ler.
// Só funciona depois que o Ricardo libera "Acesso a notificações" para o JARVIS.
class LeitorNotificacoes : NotificationListenerService() {

    companion object {
        val caixa = Mensagens.Caixa()
        private val pacotes = setOf("com.whatsapp", "com.whatsapp.w4b")

        fun liberado(context: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        fun abrirConfiguracao(context: Context) {
            val intent = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { context.startActivity(intent) } catch (e: Exception) {}
        }
    }

    override fun onCreate() {
        super.onCreate()
        Registro.iniciar(filesDir)
    }

    override fun onListenerConnected() {
        // Mensagens que já estavam na barra antes do JARVIS ligar
        caixa.limpar()
        try { activeNotifications?.forEach { guardar(it) } } catch (e: Exception) {}
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) guardar(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName !in pacotes) return
        if (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        caixa.remover(sbn.key)
    }

    private fun guardar(sbn: StatusBarNotification) {
        if (sbn.packageName !in pacotes) return
        val n = sbn.notification ?: return
        // O resumo ("5 mensagens de 3 conversas") não é uma conversa
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        // Só conversas: chamadas, "verificando mensagens" e afins não têm MessagingStyle
        val estilo = try {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        } catch (e: Exception) { null } ?: return

        val extras = n.extras
        val titulo = estilo.conversationTitle?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            ?: return
        val grupo = estilo.isGroupConversation
        val nomeGrupo = if (grupo) limparTitulo(titulo) else titulo
        val eu = estilo.user.name?.toString()

        val msgs = estilo.messages.mapNotNull { m ->
            val texto = m.text?.toString() ?: return@mapNotNull null
            val autor = m.person?.name?.toString()
            // Mensagem com o nome do próprio Ricardo é dele: não lê.
            // Sem autor: na conversa individual é o contato; no grupo não dá para saber, pula.
            if (autor != null && autor == eu) return@mapNotNull null
            if (autor == null && grupo) return@mapNotNull null
            Mensagens.Msg(
                conversa = sbn.key,
                nomeConversa = nomeGrupo,
                remetente = if (grupo) (autor ?: titulo) else titulo,
                texto = texto,
                quando = m.timestamp,
                grupo = grupo
            )
        }
        // Para conferir se a leitura funciona (sem guardar o texto das mensagens)
        val semAutor = estilo.messages.count { it.person?.name == null }
        Registro.anotar(Registro.linhaEvento(System.currentTimeMillis(),
            "WhatsApp: ${estilo.messages.size} na notificação, ${msgs.size} para ler, $semAutor sem autor" + if (grupo) ", grupo" else ""))
        val responder = acaoResponder(n)?.let { acao -> { texto: String -> enviar(acao, texto) } }
        caixa.receber(sbn.key, nomeGrupo, grupo, msgs, responder, System.currentTimeMillis())
    }

    // Grupo: "Família (3 mensagens)" ou "Família: Maria" -> "Família"
    private fun limparTitulo(t: String): String =
        t.replace(Regex("\\s*\\(\\d+ (mensagens|mensagem|messages|message)\\)\\s*$"), "")
            .substringBefore(": ")
            .trim()

    // Botão "Responder" da notificação (o que tem caixa de texto)
    private fun acaoResponder(n: Notification): Notification.Action? =
        n.actions?.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }

    private fun enviar(acao: Notification.Action, texto: String): Boolean {
        return try {
            val intent = Intent()
            val dados = Bundle()
            val entradas = acao.remoteInputs ?: return false
            for (r in entradas) dados.putCharSequence(r.resultKey, texto)
            RemoteInput.addResultsToIntent(entradas, intent, dados)
            acao.actionIntent.send(this, 0, intent)
            caixa.anotarEnviada(texto, System.currentTimeMillis())
            true
        } catch (e: PendingIntent.CanceledException) {
            false
        } catch (e: Exception) {
            false
        }
    }
}
