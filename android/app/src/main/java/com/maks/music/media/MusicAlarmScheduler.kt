package com.maks.music.media

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import com.maks.music.MainActivity
import com.maks.music.MaksApplication
import com.maks.music.core.MaksSettingsState
import java.util.Calendar
import java.util.Locale

/**
 * Планировщик музыкального будильника Макса.
 * Поддерживает однократный будильник и расписание по дням недели (маска битов Пн=0..Вс=6).
 */
object MusicAlarmScheduler {

    const val ACTION_MUSIC_ALARM = "com.maks.music.action.MUSIC_ALARM"
    private const val REQUEST_CODE_ALARM = 7021
    private const val REQUEST_CODE_SHOW = 7022

    const val ALL_DAYS_MASK = 0b1111111
    const val WEEKDAYS_MASK = 0b0011111

    fun canScheduleExact(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
    }

    /**
     * Вычисляет ближайшее время срабатывания будильника в миллисекундах (>= nowMs + 1000мс).
     * @param daysMask битовая маска дней (0=Пн, 1=Вт, ..., 6=Вс), либо 0 для однократного срабатывания.
     */
    fun computeNextTriggerMillis(
        hour: Int,
        minute: Int,
        daysMask: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        val safeHour = hour.coerceIn(0, 23)
        val safeMinute = minute.coerceIn(0, 59)
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, safeHour)
            set(Calendar.MINUTE, safeMinute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val masked = daysMask and ALL_DAYS_MASK
        if (masked == 0) {
            if (cal.timeInMillis <= nowMs + 1_000L) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
            return cal.timeInMillis
        }

        for (offset in 0..7) {
            val candidate = (cal.clone() as Calendar).apply {
                add(Calendar.DAY_OF_YEAR, offset)
            }
            if (candidate.timeInMillis <= nowMs + 1_000L) continue
            val dayBit = calendarDayToBit(candidate.get(Calendar.DAY_OF_WEEK))
            if ((masked and (1 shl dayBit)) != 0) {
                return candidate.timeInMillis
            }
        }
        cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    fun calendarDayToBit(calendarDayOfWeek: Int): Int = when (calendarDayOfWeek) {
        Calendar.MONDAY -> 0
        Calendar.TUESDAY -> 1
        Calendar.WEDNESDAY -> 2
        Calendar.THURSDAY -> 3
        Calendar.FRIDAY -> 4
        Calendar.SATURDAY -> 5
        Calendar.SUNDAY -> 6
        else -> 0
    }

    fun formatAlarmTime(hour: Int, minute: Int): String =
        String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))

    fun formatDaysSummary(daysMask: Int): String {
        val m = daysMask and ALL_DAYS_MASK
        return when (m) {
            0 -> "Один раз"
            ALL_DAYS_MASK -> "Каждый день"
            WEEKDAYS_MASK -> "Будни"
            0b1100000 -> "Выходные"
            else -> {
                val names = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс")
                names.indices.filter { (m and (1 shl it)) != 0 }.joinToString(", ") { names[it] }
            }
        }
    }

    @SuppressLint("ScheduleExactAlarm")
    fun scheduleOrCancel(context: Context, settings: MaksSettingsState): Long? {
        val appCtx = context.applicationContext
        val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return null
        val triggerIntent = Intent(appCtx, MusicAlarmReceiver::class.java).apply {
            action = ACTION_MUSIC_ALARM
        }
        val pi = PendingIntent.getBroadcast(
            appCtx,
            REQUEST_CODE_ALARM,
            triggerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        am.cancel(pi)

        if (!settings.alarmEnabled) return null

        val triggerAtMs = computeNextTriggerMillis(
            hour = settings.alarmHour,
            minute = settings.alarmMinute,
            daysMask = settings.alarmDaysMask,
        )

        val showIntent = PendingIntent.getActivity(
            appCtx,
            REQUEST_CODE_SHOW,
            Intent(appCtx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val scheduledExact = if (canScheduleExact(appCtx)) {
            runCatching {
                am.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAtMs, showIntent), pi)
                true
            }.getOrDefault(false)
        } else {
            false
        }

        if (!scheduledExact) {
            runCatching {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            }
        }
        return triggerAtMs
    }
}

class MusicAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val app = context.applicationContext as? MaksApplication ?: return
        val cfg = app.settingsStore.state.value

        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED -> {
                MusicAlarmScheduler.scheduleOrCancel(context, cfg)
                return
            }
            MusicAlarmScheduler.ACTION_MUSIC_ALARM -> {
                if (!cfg.alarmEnabled) return

                // Держим процессор активным на время старта аудиосервиса и плавного запуска трека
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                val wakeLock = runCatching {
                    pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MaksMusic:AlarmWake")?.apply {
                        setReferenceCounted(false)
                        acquire(20_000L)
                    }
                }.getOrNull()

                if ((cfg.alarmDaysMask and MusicAlarmScheduler.ALL_DAYS_MASK) == 0) {
                    app.settingsStore.setAlarmEnabled(false)
                } else {
                    MusicAlarmScheduler.scheduleOrCancel(context, cfg)
                }

                val pending = goAsync()
                app.musicController.startAlarmPlayback(
                    source = cfg.alarmSource,
                    fadeInSec = cfg.alarmFadeInSec,
                    onReadyBanner = { message ->
                        app.showAlarmBanner(message)
                    },
                    onFinishedDispatch = {
                        runCatching { if (wakeLock?.isHeld == true) wakeLock.release() }
                        runCatching { pending.finish() }
                    },
                )
            }
        }
    }
}
