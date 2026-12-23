package com.xthanLv.cosmicreminder

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput

class ReminderReceiver : BroadcastReceiver() {

    companion object {
        const val CHANNEL_ID = "cosmic_reminder_channel"
        const val NOTIF_ID = 777

        const val DELAY_IDLE_MIN = 38L
        const val DELAY_PROGRESS_MIN = 28L

        const val ACTION_ASK_TASK = "com.xthan.cosmicreminder.ASK_TASK"
        const val ACTION_SUBMIT_TASK = "com.xthan.cosmicreminder.SUBMIT_TASK"
        const val ACTION_ASK_PROGRESS = "com.xthan.cosmicreminder.ASK_PROGRESS"
        const val ACTION_SUBMIT_RATING = "com.xthan.cosmicreminder.SUBMIT_RATING"
        const val ACTION_SUBMIT_DETAILS = "com.xthan.cosmicreminder.SUBMIT_DETAILS"

        const val KEY_REPLY_TASK = "reply_task"
        const val KEY_REPLY_RATING = "reply_rating"
        const val KEY_REPLY_DETAILS = "reply_details"

        private fun receiverIntent(context: Context, action: String): Intent =
            Intent(context, ReminderReceiver::class.java).apply {
                this.action = action
                `package` = context.packageName
            }

        fun scheduleAlarm(context: Context, delayMinutes: Long, action: String) {
            val triggerAt = System.currentTimeMillis() + (delayMinutes * 60_000L)
            scheduleAlarmAt(context, triggerAt, action)
        }

        fun rearmStoredAlarm(context: Context) {
            val triggerAt = ReminderStorage.getNextTriggerAt(context)
            val action = ReminderStorage.getNextTriggerType(context)
            if (triggerAt > System.currentTimeMillis() && action.isNotEmpty()) {
                scheduleAlarmAt(context, triggerAt, action)
            }
        }

        private fun scheduleAlarmAt(context: Context, triggerAtMs: Long, action: String) {
            cancelAlarms(context)
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(
                context,
                action.hashCode(),
                receiverIntent(context, action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.canScheduleExactAlarms()
            } else {
                true
            }

            if (canExact) {
                try {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                } catch (_: SecurityException) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
                }
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            }
            ReminderStorage.setNextTrigger(context, triggerAtMs, action)
        }

        fun cancelAlarms(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            listOf(ACTION_ASK_TASK, ACTION_ASK_PROGRESS).forEach { act ->
                val pi = PendingIntent.getBroadcast(
                    context,
                    act.hashCode(),
                    receiverIntent(context, act),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                am.cancel(pi)
            }
        }

        private fun openAppIntent(context: Context): PendingIntent {
            val i = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                `package` = context.packageName
            }
            return PendingIntent.getActivity(
                context,
                0,
                i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        fun showAskTaskNotification(context: Context) {
            val remoteInput = RemoteInput.Builder(KEY_REPLY_TASK)
                .setLabel("What are you working on?")
                .build()

            val replyPi = PendingIntent.getBroadcast(
                context,
                101,
                receiverIntent(context, ACTION_SUBMIT_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            val action = NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send,
                "Set Task",
                replyPi
            ).addRemoteInput(remoteInput).build()

            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Cosmic Check-In")
                .setContentText("Hey, what are you trying to do rn?")
                .setContentIntent(openAppIntent(context))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .addAction(action)
                .setAutoCancel(true)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, notif)
        }

        fun showAskProgressNotification(context: Context, task: String) {
            val remoteInput = RemoteInput.Builder(KEY_REPLY_RATING)
                .setLabel("Type 1 (not much) to 5 (complete)")
                .build()

            val replyPi = PendingIntent.getBroadcast(
                context,
                102,
                receiverIntent(context, ACTION_SUBMIT_RATING),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            val action = NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send,
                "Rate 1–5",
                replyPi
            ).addRemoteInput(remoteInput).build()

            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Progress Check: $task")
                .setContentText("On a scale of 1 to 5, how much progress have you made?")
                .setContentIntent(openAppIntent(context))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .addAction(action)
                .setAutoCancel(true)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, notif)
        }

        fun showAskDetailsNotification(context: Context, task: String, rating: Int) {
            val remoteInput = RemoteInput.Builder(KEY_REPLY_DETAILS)
                .setLabel("Details needed to finish...")
                .build()

            val replyIntent = receiverIntent(context, ACTION_SUBMIT_DETAILS).apply {
                putExtra("rating", rating)
            }
            val replyPi = PendingIntent.getBroadcast(
                context,
                103,
                replyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            val action = NotificationCompat.Action.Builder(
                android.R.drawable.ic_menu_send,
                "Add Details",
                replyPi
            ).addRemoteInput(remoteInput).build()

            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Rated $rating/5 — $task")
                .setContentText("Add any details you need to finish it:")
                .setContentIntent(openAppIntent(context))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .addAction(action)
                .setAutoCancel(true)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, notif)
        }

        fun showClearedNotification(context: Context, task: String) {
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("5★ Complete!")
                .setContentText("Okay, I'll clear \"$task\" off the agenda. Tap to add a new one or wait 38m.")
                .setContentIntent(openAppIntent(context))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setAutoCancel(true)
                .build()

            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, notif)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> {
                if (ReminderStorage.isLoopEnabled(context)) {
                    val current = ReminderStorage.getCurrentTask(context)
                    if (current.isEmpty()) {
                        scheduleAlarm(context, DELAY_IDLE_MIN, ACTION_ASK_TASK)
                    } else {
                        scheduleAlarm(context, DELAY_PROGRESS_MIN, ACTION_ASK_PROGRESS)
                    }
                }
            }

            ACTION_ASK_TASK -> {
                val current = ReminderStorage.getCurrentTask(context)
                if (current.isEmpty()) {
                    showAskTaskNotification(context)
                } else {
                    showAskProgressNotification(context, current)
                }
            }

            ACTION_SUBMIT_TASK -> {
                val reply = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(KEY_REPLY_TASK)?.toString()?.trim().orEmpty()
                if (reply.isNotEmpty()) {
                    ReminderStorage.startTask(context, reply)
                    scheduleAlarm(context, DELAY_PROGRESS_MIN, ACTION_ASK_PROGRESS)
                    val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.cancel(NOTIF_ID)
                }
            }

            ACTION_ASK_PROGRESS -> {
                val current = ReminderStorage.getCurrentTask(context)
                if (current.isNotEmpty()) {
                    showAskProgressNotification(context, current)
                } else {
                    showAskTaskNotification(context)
                }
            }

            ACTION_SUBMIT_RATING -> {
                val raw = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(KEY_REPLY_RATING)?.toString()?.trim().orEmpty()
                val rating = raw.filter { it.isDigit() }.take(1).toIntOrNull() ?: 3
                val task = ReminderStorage.getCurrentTask(context)

                if (rating >= 5) {
                    ReminderStorage.completeCurrentTask(context)
                    scheduleAlarm(context, DELAY_IDLE_MIN, ACTION_ASK_TASK)
                    showClearedNotification(context, task)
                } else {
                    showAskDetailsNotification(context, task, rating.coerceIn(1, 4))
                }
            }

            ACTION_SUBMIT_DETAILS -> {
                val details = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(KEY_REPLY_DETAILS)?.toString()?.trim().orEmpty()
                val rating = intent.getIntExtra("rating", 3)
                if (details.isNotEmpty()) {
                    ReminderStorage.appendNote(context, "Rated $rating/5 — $details")
                } else {
                    ReminderStorage.appendNote(context, "Rated $rating/5 — still working on it")
                }
                scheduleAlarm(context, DELAY_PROGRESS_MIN, ACTION_ASK_PROGRESS)
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(NOTIF_ID)
            }
        }
    }
}
