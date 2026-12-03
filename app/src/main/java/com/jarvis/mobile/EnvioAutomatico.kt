package com.jarvis.mobile

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

// Toca em "Enviar" no WhatsApp, só logo depois que o Ricardo confirma o envio por voz
class EnvioAutomatico : AccessibilityService() {

    companion object {
        @Volatile private var pendenteAte = 0L

        // Libera um único envio nos próximos segundos
        fun armar(segundos: Int = 20) {
            pendenteAte = SystemClock.elapsedRealtime() + segundos * 1000L
        }

        fun desarmar() {
            pendenteAte = 0L
        }

        private fun armado() = SystemClock.elapsedRealtime() < pendenteAte

        // O Ricardo já ligou o serviço nas configurações de acessibilidade?
        fun ativo(context: Context): Boolean {
            val lista = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val nome = ComponentName(context, EnvioAutomatico::class.java)
            return lista.split(':').any {
                it.equals(nome.flattenToString(), true) || it.equals(nome.flattenToShortString(), true)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!armado()) return
        val raiz = rootInActiveWindow ?: return
        val botao = botaoEnviar(raiz) ?: return
        if (clicar(botao)) {
            // Se foi o "OK" do compartilhamento, fica atento só mais uns segundos, caso venha um "Enviar"
            val foiOk = botao.text?.toString()?.trim().equals("OK", true) || botao.viewIdResourceName == "android:id/button1"
            if (foiOk) armar(8) else desarmar()
            android.widget.Toast.makeText(this, "JARVIS: enviado", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    override fun onInterrupt() {}

    private fun botaoEnviar(raiz: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        // No áudio, o WhatsApp pergunta: Deseja compartilhar com "Fulano"? (Cancelar / OK)
        val pergunta = listOf("compartilhar com", "share with").any {
            raiz.findAccessibilityNodeInfosByText(it).any { n -> n.isVisibleToUser }
        }
        if (pergunta) {
            raiz.findAccessibilityNodeInfosByViewId("android:id/button1").firstOrNull { it.isVisibleToUser }?.let { return it }
            raiz.findAccessibilityNodeInfosByText("OK").firstOrNull {
                it.isVisibleToUser && it.text?.toString()?.trim().equals("OK", true)
            }?.let { return it }
        }
        for (id in listOf("com.whatsapp:id/send", "com.whatsapp.w4b:id/send")) {
            raiz.findAccessibilityNodeInfosByViewId(id).firstOrNull { it.isVisibleToUser }?.let { return it }
        }
        // Se o WhatsApp mudar o nome interno do botão, procura pela descrição "Enviar"
        // (no áudio, o WhatsApp pode perguntar "Enviar para Fulano?" com um botão "Enviar")
        for (t in listOf("Enviar", "Send")) {
            raiz.findAccessibilityNodeInfosByText(t).firstOrNull {
                it.isVisibleToUser && (it.contentDescription?.toString().equals(t, true) ||
                    it.text?.toString()?.trim().equals(t, true))
            }?.let { return it }
        }
        return null
    }

    private fun clicar(no: AccessibilityNodeInfo): Boolean {
        var atual: AccessibilityNodeInfo? = no
        while (atual != null) {
            if (atual.isClickable && atual.isEnabled) return atual.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            atual = atual.parent
        }
        return false
    }
}
