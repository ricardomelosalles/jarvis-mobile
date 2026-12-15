package com.jarvis.mobile

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

// Estado compartilhado entre o serviço (que ouve) e a tela (que mostra)
object Painel {
    var estado by mutableStateOf(EstadoJarvis.ESPERA)
    var legenda by mutableStateOf("")
    var assistente by mutableStateOf<Assistente?>(null)
    var pausadoPeloUsuario by mutableStateOf(false)
}

// Serviço em primeiro plano: mantém o JARVIS ouvindo com o app fechado ou a tela bloqueada
class JarvisServico : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val canal = NotificationChannel(CANAL, "JARVIS ativo", NotificationManager.IMPORTANCE_LOW)
        canal.description = "Mostra que o JARVIS está ouvindo"
        getSystemService(NotificationManager::class.java).createNotificationChannel(canal)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACAO_PAUSAR -> {
                Painel.pausadoPeloUsuario = true
                Painel.assistente?.pausar()
                Painel.legenda = "Pausado. Toque na barra para voltar a ouvir."
            }
            ACAO_RETOMAR -> {
                Painel.pausadoPeloUsuario = false
                Painel.legenda = ""
                Painel.assistente?.retomar()
            }
            ACAO_DESLIGAR -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }

        val temMicrofone = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!temMicrofone) {
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            ServiceCompat.startForeground(
                this, ID_NOTIFICACAO, notificacao(),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
            )
        } catch (e: Exception) {
            Painel.legenda = "Não consegui ficar em segundo plano: ${e.message}"
            stopSelf()
            return START_NOT_STICKY
        }

        if (Painel.assistente == null) {
            VozPremium.usarHumbertoUmaVez(this)
            Painel.assistente = Assistente(
                context = this,
                aoMudarEstado = { Painel.estado = it },
                aoMostrar = { Painel.legenda = it }
            ).also { it.iniciar() }
        }
        // Se o sistema fechar o JARVIS para economizar bateria, o Android tenta religá-lo sozinho
        return START_STICKY
    }

    override fun onDestroy() {
        Painel.assistente?.encerrar()
        Painel.assistente = null
        Painel.pausadoPeloUsuario = false
        Painel.estado = EstadoJarvis.ESPERA
        Painel.legenda = "JARVIS desligado. Toque na barra para ligar."
        super.onDestroy()
    }

    private fun notificacao(): Notification {
        val pausado = Painel.pausadoPeloUsuario
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val abrirApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            flags
        )
        val alternar = PendingIntent.getService(
            this, 1,
            Intent(this, JarvisServico::class.java).setAction(if (pausado) ACAO_RETOMAR else ACAO_PAUSAR),
            flags
        )
        val desligar = PendingIntent.getService(
            this, 2,
            Intent(this, JarvisServico::class.java).setAction(ACAO_DESLIGAR),
            flags
        )
        return NotificationCompat.Builder(this, CANAL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(if (pausado) "JARVIS pausado" else "JARVIS ouvindo")
            .setContentText(if (pausado) "Toque em Retomar para voltar a ouvir" else "Diga \"Jarvis\" a qualquer momento")
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(abrirApp)
            .addAction(0, if (pausado) "Retomar" else "Pausar", alternar)
            .addAction(0, "Desligar", desligar)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        const val CANAL = "jarvis_ativo"
        const val ID_NOTIFICACAO = 1
        const val ACAO_PAUSAR = "com.jarvis.mobile.PAUSAR"
        const val ACAO_RETOMAR = "com.jarvis.mobile.RETOMAR"
        const val ACAO_DESLIGAR = "com.jarvis.mobile.DESLIGAR"
    }
}
