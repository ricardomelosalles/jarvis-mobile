package com.jarvis.mobile

import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager

// Guarda a ação que espera o desbloqueio (digital, rosto ou PIN)
object Desbloqueio {
    var acao: (() -> Unit)? = null

    fun concluir(liberado: Boolean) {
        val a = acao
        acao = null
        if (liberado) a?.invoke()
        // Digital cancelada: o envio automático do WhatsApp não pode ficar esperando
        else EnvioAutomatico.desarmar()
    }
}

// Tela invisível que aparece sobre a tela bloqueada e pede a digital do Android
class DesbloqueioActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }

        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) {
            Desbloqueio.concluir(true)
            finish()
            return
        }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                Desbloqueio.concluir(true)
                finish()
            }
            override fun onDismissCancelled() {
                Desbloqueio.concluir(false)
                finish()
            }
            override fun onDismissError() {
                Desbloqueio.concluir(false)
                finish()
            }
        })
    }
}
