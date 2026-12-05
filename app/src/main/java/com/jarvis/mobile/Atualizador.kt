package com.jarvis.mobile

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// Atualiza o JARVIS pela internet: o GitHub publica cada build aprovado (testes verdes) como "release",
// e o próprio JARVIS baixa e instala por dentro, sem abrir arquivo nem baixar APK à mão.
// No Android 12 ou mais novo, a partir da segunda atualização ele instala sozinho, sem pedir "Instalar"
// (na primeira o Android ainda pede uma confirmação, porque o JARVIS atual foi instalado à mão).
// Se o celular recusar a instalação por dentro, cai no jeito antigo (tela "Instalar" do Android).
object Atualizador {
    private const val ENDERECO = "https://github.com/ricardomelosalles/jarvis-mobile/releases/latest/download/"

    data class Novidade(val versao: Int, val nome: String)
    data class Verificacao(val novidade: Novidade?, val erro: String?)

    private val main = Handler(Looper.getMainLooper())
    @Volatile private var baixando = false
    private var ultimaConsulta = 0L
    private var ultimaResposta: Verificacao? = null

    // Pergunta ao GitHub se há versão nova. forcar = false usa a resposta guardada por 30 minutos.
    fun verificar(forcar: Boolean = false, aoTerminar: (Verificacao) -> Unit) {
        val guardada = ultimaResposta
        if (!forcar && guardada != null && System.currentTimeMillis() - ultimaConsulta < 30 * 60_000L) {
            aoTerminar(guardada)
            return
        }
        Thread {
            val r = try {
                val json = JSONObject(baixarTexto(ENDERECO + "versao.json"))
                val versao = json.optInt("versao", 0)
                val nova = if (versao > BuildConfig.VERSION_CODE) Novidade(versao, json.optString("nome", "$versao")) else null
                Verificacao(nova, null)
            } catch (e: Exception) {
                Verificacao(null, e.message ?: "sem internet")
            }
            main.post {
                if (r.erro == null) {
                    ultimaConsulta = System.currentTimeMillis()
                    ultimaResposta = r
                }
                aoTerminar(r)
            }
        }.start()
    }

    // Baixa o APK novo e abre a tela de instalação do Android. aoMostrar recebe o andamento.
    fun baixarEInstalar(context: Context, aoMostrar: (String) -> Unit) {
        if (baixando) return
        // Na primeira vez, o Android pede para liberar "instalar apps desconhecidos" para o JARVIS
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            aoMostrar("Libere \"Permitir desta fonte\" para o JARVIS e peça a atualização de novo.")
            abrir(context, Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
            return
        }
        baixando = true
        aoMostrar("Baixando a atualização...")
        Thread {
            val apk = File(context.cacheDir, "atualizacao/jarvis.apk")
            val ok = try {
                apk.parentFile?.mkdirs()
                baixarArquivo(ENDERECO + "jarvis.apk", apk) { pct -> main.post { aoMostrar("Baixando a atualização... $pct%") } }
                apk.length() > 1_000_000L
            } catch (e: Exception) {
                false
            }
            main.post {
                baixando = false
                if (!ok) {
                    aoMostrar("Não consegui baixar a atualização. Verifique a internet e tente de novo.")
                    return@post
                }
                // Copiar o APK para o instalador leva alguns segundos: fora da tela principal
                Thread { instalar(context, apk) { msg -> main.post { aoMostrar(msg) } } }.start()
            }
        }.start()
    }

    // Instala por dentro (PackageInstaller). Quando termina, o Android fecha o JARVIS e o AposAtualizar o religa.
    private fun instalar(context: Context, apk: File, aoMostrar: (String) -> Unit) {
        try {
            val instalador = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            if (Build.VERSION.SDK_INT >= 34) params.setRequestUpdateOwnership(true)
            val id = instalador.createSession(params)
            instalador.openSession(id).use { sessao ->
                apk.inputStream().use { entrada ->
                    sessao.openWrite("jarvis.apk", 0, apk.length()).use { saida ->
                        entrada.copyTo(saida, 64 * 1024)
                        sessao.fsync(saida)
                    }
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val resultado = PendingIntent.getBroadcast(
                    context, id, Intent(context, ResultadoAtualizacao::class.java).setPackage(context.packageName), flags
                )
                sessao.commit(resultado.intentSender)
            }
            aoMostrar("Instalando a atualização... O JARVIS vai fechar e voltar sozinho.")
        } catch (e: Exception) {
            instalarPelaTela(context, apk, aoMostrar)
        }
    }

    // Jeito antigo: abre a tela "Instalar" do Android
    fun instalarPelaTela(context: Context, apk: File, aoMostrar: (String) -> Unit) {
        if (!apk.exists()) {
            aoMostrar("Não encontrei a atualização baixada. Peça de novo.")
            return
        }
        aoMostrar("Atualização baixada. Toque em Instalar.")
        val uri = FileProvider.getUriForFile(context, context.packageName + ".arquivos", apk)
        abrir(
            context,
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }

    fun apkBaixado(context: Context) = File(context.cacheDir, "atualizacao/jarvis.apk")

    private fun abrir(context: Context, intent: Intent) {
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            android.widget.Toast.makeText(context, "Não consegui abrir a instalação.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    private fun conectar(endereco: String, tempoLeitura: Int): HttpURLConnection {
        val con = URL(endereco).openConnection() as HttpURLConnection
        con.connectTimeout = 10_000
        con.readTimeout = tempoLeitura
        con.instanceFollowRedirects = true
        con.setRequestProperty("Cache-Control", "no-cache")
        if (con.responseCode !in 200..299) {
            val codigo = con.responseCode
            con.disconnect()
            error("erro $codigo")
        }
        return con
    }

    private fun baixarTexto(endereco: String): String {
        val con = conectar(endereco, 15_000)
        try {
            return con.inputStream.bufferedReader().use { it.readText() }
        } finally {
            con.disconnect()
        }
    }

    private fun baixarArquivo(endereco: String, destino: File, progresso: (Int) -> Unit) {
        val con = conectar(endereco, 60_000)
        try {
            val total = con.contentLengthLong
            var lido = 0L
            var ultimo = -1
            val temp = File(destino.path + ".tmp")
            con.inputStream.use { entrada ->
                temp.outputStream().use { saida ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = entrada.read(buffer)
                        if (n < 0) break
                        saida.write(buffer, 0, n)
                        lido += n
                        if (total > 0) {
                            val pct = (lido * 100 / total).toInt()
                            if (pct >= ultimo + 10) {
                                ultimo = pct
                                progresso(pct)
                            }
                        }
                    }
                }
            }
            if (total > 0 && lido != total) error("download incompleto")
            if (!temp.renameTo(destino)) error("não consegui salvar")
        } finally {
            con.disconnect()
        }
    }
}

// Resposta do Android sobre a instalação por dentro
class ResultadoAtualizacao : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Primeira vez (ou celular que exige): o Android pede uma confirmação
                @Suppress("DEPRECATION")
                val confirmar: Intent? = if (Build.VERSION.SDK_INT >= 33)
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                try {
                    if (confirmar != null) context.startActivity(confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (e: Exception) {
                    Atualizador.instalarPelaTela(context, Atualizador.apkBaixado(context)) { Painel.legenda = it }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Painel.legenda = "Atualização instalada."
            else -> {
                // Recusou por dentro (ex.: proteção do celular): usa a tela "Instalar" do Android
                val motivo = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""
                Painel.legenda = "Instalação por dentro recusada ($motivo). Abrindo a tela do Android..."
                Atualizador.instalarPelaTela(context, Atualizador.apkBaixado(context)) { Painel.legenda = it }
            }
        }
    }
}

// Depois de atualizado, o Android avisa o JARVIS: ele religa a escuta e avisa na barra de notificações
class AposAtualizar : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        try { Atualizador.apkBaixado(context).delete() } catch (e: Exception) {}
        var religou = false
        // Com a permissão de "sobrepor a outros apps", reabre a tela do JARVIS, que religa tudo
        if (Settings.canDrawOverlays(context)) {
            try {
                context.startActivity(
                    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                religou = true
            } catch (e: Exception) {}
        }
        if (!religou) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, JarvisServico::class.java))
            } catch (e: Exception) {}
        }
        val gerenciador = context.getSystemService(NotificationManager::class.java)
        gerenciador.createNotificationChannel(
            NotificationChannel(CANAL, "Atualizações do JARVIS", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val abrir = PendingIntent.getActivity(
            context, 7, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        gerenciador.notify(
            ID, NotificationCompat.Builder(context, CANAL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("JARVIS atualizado (versão ${BuildConfig.VERSION_NAME})")
                .setContentText("Se ele não estiver ouvindo, toque aqui para abrir.")
                .setContentIntent(abrir)
                .setAutoCancel(true)
                .build()
        )
    }

    companion object {
        const val CANAL = "jarvis_atualizacao"
        const val ID = 4207
    }
}
