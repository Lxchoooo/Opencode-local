package ai.opencode.app.local

import ai.opencode.app.R
import ai.opencode.feature.settings.*
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.work.*
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*

/** A single opt-in periodic audit. No engine, network, shell, or browser startup. */
class ScheduledMaintenance(context: Context, parameters: WorkerParameters) : CoroutineWorker(context,parameters) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val prefs = applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        if (prefs.getString("work",null) != id.toString()) return@withContext Result.success()
        val root = applicationContext.noBackupFilesDir
        val projects = LocalDeviceSettings(applicationContext).projects().size
        val line = "${System.currentTimeMillis()}|${root.usableSpace / 1048576}|${projects}"
        synchronized(lock) {
            if (prefs.getString("work",null) != id.toString()) return@synchronized Result.success()
            val history = (listOf(line) + prefs.getString("history","").orEmpty().lines().filter { it.isNotBlank() }).take(20)
            if (prefs.edit().putString("history",history.joinToString("\n")).commit()) Result.success() else Result.retry()
        }
    }
    companion object {
        const val NAME = "standalone-storage-audit-v1"
        val lock = Any()

        internal fun firstDelay(minute: Int, now: java.time.ZonedDateTime): Long {
            if (minute == -1) return 15_000L
            require(minute in 0..1439)
            val time = java.time.LocalTime.of(minute / 60, minute % 60)
            val today = now.toLocalDate()
            fun at(day: java.time.LocalDate) = day.atTime(time).atZone(now.zone)
            val start = at(today).takeIf { it.isAfter(now) } ?: at(today.plusDays(1))
            return java.time.Duration.between(now,start).toMillis()
        }
    }
}

@Composable
internal fun AutomationSettings() {
    val context = LocalContext.current.applicationContext
    val manager = remember { WorkManager.getInstance(context) }
    val prefs = remember { context.getSharedPreferences(ScheduledMaintenance.NAME, Context.MODE_PRIVATE) }
    val jobs by remember { manager.getWorkInfosForUniqueWorkFlow(ScheduledMaintenance.NAME) }.collectAsState(emptyList())
    val active = jobs.firstOrNull { !it.state.isFinished }
    var period by remember { mutableIntStateOf(prefs.getInt("hours",24)) }
    var minute by remember { mutableIntStateOf(prefs.getInt("minute",-1)) }
    val host = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val history = remember(jobs,revision) { prefs.getString("history","").orEmpty().lines().filter { it.isNotBlank() } }
    val fmt = remember { DateFormat.getDateTimeInstance() }
    fun change(start: Boolean, delete: Boolean = false) {
        if (running) return
        val hours=period
        val startMinute=minute
        running = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (start) {
                        val request = PeriodicWorkRequestBuilder<ScheduledMaintenance>(hours.toLong(),TimeUnit.HOURS)
                            .setInitialDelay(ScheduledMaintenance.firstDelay(startMinute,java.time.ZonedDateTime.now()),TimeUnit.MILLISECONDS).setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build()
                        val before=prefs.getString("work",null)
                        synchronized(ScheduledMaintenance.lock) {
                            check(prefs.edit().putString("work",request.id.toString()).commit())
                        }
                        try {
                            manager.enqueueUniquePeriodicWork(ScheduledMaintenance.NAME,ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,request).result.get()
                        } catch (failure:Exception) {
                            synchronized(ScheduledMaintenance.lock) {
                                if(prefs.getString("work",null)==request.id.toString()) prefs.edit().putString("work",before).commit()
                            }
                            throw failure
                        }
                        check(prefs.edit().putInt("hours",hours).putInt("minute",startMinute).commit())
                    } else {
                        manager.cancelUniqueWork(ScheduledMaintenance.NAME).result.get()
                        synchronized(ScheduledMaintenance.lock) {
                            val editor = prefs.edit().remove("work")
                            if (delete) editor.clear()
                            check(editor.commit())
                        }
                    }
                }
                if(delete) { period=24;minute=-1 }
                revision++
                error = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
            finally { running = false }
        }
    }
    LazyColumn {
        item {
            SettingsSection(header = stringResource(R.string.auto_job), description = stringResource(R.string.auto_note)) {
                val next = active?.nextScheduleTimeMillis?.takeIf { it in 1 until Long.MAX_VALUE }
                SettingsRow(title = active?.state?.name ?: stringResource(R.string.auto_off),symbol = "clock",tint = SettingsTint.Indigo,
                    value = next?.let { stringResource(R.string.auto_next,fmt.format(Date(it))) }, showsChevron = false)
                Row(Modifier.fillMaxWidth().padding(horizontal=8.dp)) {
                    listOf(6,12,24,168).forEach { h ->
                        TextButton(enabled=!running,onClick = { period = h }) { Text((if (period == h) "✓ " else "") + "$h h") }
                    }
                }
                val displayTime = if(minute<0) stringResource(R.string.auto_soon)
                    else java.time.LocalTime.of(minute/60,minute%60).toString()
                SettingsButtonRow(title=stringResource(R.string.auto_start,displayTime),enabled=!running,onClick={
                    val now=java.time.LocalTime.now()
                    val initial=if(minute<0) now.plusHours(1) else java.time.LocalTime.of(minute/60,minute%60)
                    android.app.TimePickerDialog(host,{ _,hour,min -> minute=hour*60+min },
                        initial.hour,initial.minute,android.text.format.DateFormat.is24HourFormat(host)).show()
                })
                if(minute>=0) SettingsButtonRow(title=stringResource(R.string.auto_soon),enabled=!running,onClick={minute=-1})
                SettingsButtonRow(title = stringResource(R.string.auto_save), enabled = !running,onClick = {change(true)})
                if (active != null) SettingsButtonRow(title = stringResource(R.string.auto_pause),enabled = !running,onClick = {change(false)})
                if (active != null || prefs.contains("hours")) SettingsButtonRow(title = stringResource(R.string.auto_remove),enabled = !running,onClick = {change(false,true)})
                if (error) Text(stringResource(R.string.local_settings_error))
            }
        }
        items(history.size) { i ->
            val row = history[i].split('|')
            if (row.size == 3) SettingsSection {
                SettingsRow(fmt.format(Date(row[0].toLongOrNull() ?: 0)),null,value=stringResource(R.string.auto_report,row[1],row[2]),showsChevron=false)
            }
        }
    }
}
