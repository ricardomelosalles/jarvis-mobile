package com.jarvis.mobile

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.widget.Toast
import androidx.core.content.ContextCompat

// Liga e desliga o microfone do fone Bluetooth só durante a conversa
object Fone {
    private var ativo = false

    // Chama o JARVIS assim que ele estiver pronto (espera até 10 segundos)
    fun chamarQuandoPronto() {
        val main = Handler(Looper.getMainLooper())
        var tentativas = 0
        fun tentar() {
            val a = Painel.assistente
            if (a != null && a.pronto()) {
                a.acordar(viaFone = true)
            } else if (++tentativas < 40) {
                main.postDelayed({ tentar() }, 250L)
            }
        }
        tentar()
    }

    fun ligarMicrofone(context: Context): Boolean {
        val am = context.getSystemService(AudioManager::class.java) ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= 31) {
                val bt = am.availableCommunicationDevices
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO } ?: return false
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                ativo = am.setCommunicationDevice(bt)
                ativo
            } else {
                ativo = ligarLegado(am)
                ativo
            }
        } catch (e: Exception) {
            false
        }
    }

    fun desligarMicrofone(context: Context) {
        if (!ativo) return
        ativo = false
        val am = context.getSystemService(AudioManager::class.java) ?: return
        try {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice() else desligarLegado(am)
            am.mode = AudioManager.MODE_NORMAL
        } catch (e: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    private fun ligarLegado(am: AudioManager): Boolean {
        if (!am.isBluetoothScoAvailableOffCall) return false
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        am.startBluetoothSco()
        am.isBluetoothScoOn = true
        return true
    }

    @Suppress("DEPRECATION")
    private fun desligarLegado(am: AudioManager) {
        am.stopBluetoothSco()
        am.isBluetoothScoOn = false
    }
}

// Aberta pelo botão de assistente do fone (ou pelo Android): chama o JARVIS ouvindo pelo fone
class VozFoneActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        }
        Toast.makeText(applicationContext, "JARVIS: ouvindo pelo fone", Toast.LENGTH_SHORT).show()
        if (Painel.assistente == null) {
            ContextCompat.startForegroundService(this, Intent(this, JarvisServico::class.java))
        }
        Fone.chamarQuandoPronto()
        finish()
    }
}
