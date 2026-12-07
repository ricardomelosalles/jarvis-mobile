package com.jarvis.mobile

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.util.TimeZone

// Agenda do celular (Google Agenda): ler os compromissos e criar um novo depois do "sim"
object Calendario {

    fun podeLer(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun podeEscrever(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    // Abre a tela do JARVIS nas configurações (Permissões > Agenda)
    fun abrirPermissoes(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { context.startActivity(intent) } catch (e: Exception) {}
    }

    // Compromissos que acontecem (mesmo em parte) entre de e ate, já com os repetidos
    fun eventos(context: Context, de: Long, ate: Long): List<Agenda.Evento> {
        val dia = 86_400_000L
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            // Um dia a mais de cada lado: o compromisso de dia inteiro vem marcado no horário de Londres
            ContentUris.appendId(it, de - dia)
            ContentUris.appendId(it, ate + dia)
        }.build()
        val campos = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION
        )
        val lista = mutableListOf<Agenda.Evento>()
        context.contentResolver.query(
            uri, campos, "${CalendarContract.Instances.VISIBLE} = 1", null, "${CalendarContract.Instances.BEGIN} ASC"
        )?.use { c ->
            val fuso = TimeZone.getDefault()
            while (c.moveToNext()) {
                val diaInteiro = c.getInt(3) == 1
                var inicio = c.getLong(1)
                var fim = c.getLong(2)
                if (diaInteiro) {
                    // 8 de dezembro 00:00 em Londres vira 8 de dezembro 00:00 aqui
                    inicio -= fuso.getOffset(inicio)
                    fim -= fuso.getOffset(fim)
                }
                if (inicio < ate && fim > de) {
                    lista.add(Agenda.Evento(c.getString(0) ?: "", inicio, fim, diaInteiro, c.getString(4) ?: ""))
                }
            }
        }
        return lista
    }

    // Agenda principal da conta Google (ou a primeira em que dá para escrever)
    private fun agendaPrincipal(context: Context): Long? {
        val campos = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.ACCOUNT_TYPE
        )
        val filtro = "${CalendarContract.Calendars.VISIBLE} = 1 AND " +
            "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ${CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR}"
        var melhor: Long? = null
        var nota = -1
        context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, campos, filtro, null, null)?.use { c ->
            while (c.moveToNext()) {
                val n = (if (c.getInt(1) == 1) 2 else 0) + (if (c.getString(2) == "com.google") 1 else 0)
                if (n > nota) {
                    nota = n
                    melhor = c.getLong(0)
                }
            }
        }
        return melhor
    }

    // Cria o compromisso com aviso 30 minutos antes. Devolve false se não conseguiu.
    fun criar(context: Context, titulo: String, inicio: Long, fim: Long): Boolean {
        return try {
            val agenda = agendaPrincipal(context) ?: return false
            val ev = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, agenda)
                put(CalendarContract.Events.TITLE, titulo)
                put(CalendarContract.Events.DTSTART, inicio)
                put(CalendarContract.Events.DTEND, fim)
                put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
                put(CalendarContract.Events.HAS_ALARM, 1)
            }
            val novo = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, ev) ?: return false
            val aviso = ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, ContentUris.parseId(novo))
                put(CalendarContract.Reminders.MINUTES, 30)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            }
            context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, aviso)
            true
        } catch (e: Exception) {
            false
        }
    }
}
