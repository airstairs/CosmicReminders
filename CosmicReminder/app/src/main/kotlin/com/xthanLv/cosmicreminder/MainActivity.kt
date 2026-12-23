package com.xthanLv.cosmicreminder

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var requestedExactAlarmSettings = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        createNotificationChannel()
        requestPermissionsIfNeeded()

        webView = findViewById(R.id.webview)
        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = true

        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pushStateToWebView()
            }
        }
        webView.addJavascriptInterface(AndroidBridge(this), "Android")
        webView.loadUrl("file:///android_asset/index.html")
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pushStateToWebView()
    }

    override fun onResume() {
        super.onResume()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ReminderStorage.isLoopEnabled(this)) {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (am.canScheduleExactAlarms() && ReminderStorage.hasPendingAlarm(this)) {
                ReminderReceiver.rearmStoredAlarm(this)
            }
        }
        pushStateToWebView()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                ReminderReceiver.CHANNEL_ID,
                "Cosmic Check-Ins",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "38-min task prompt and 28-min progress check-ins"
                enableVibration(true)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun requestPermissionsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                100
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !requestedExactAlarmSettings) {
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!alarmManager.canScheduleExactAlarms()) {
                requestedExactAlarmSettings = true
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:$packageName")
                }
                try {
                    startActivity(intent)
                } catch (_: Exception) {
                    requestedExactAlarmSettings = false
                }
            }
        }
    }

    fun pushStateToWebView() {
        if (!::webView.isInitialized) return
        val json = ReminderStorage.getStateJson(this)
        runOnUiThread {
            webView.evaluateJavascript("window.onNativeState && window.onNativeState($json);", null)
        }
    }

    inner class AndroidBridge(private val activity: MainActivity) {
        @JavascriptInterface
        fun getState(): String = ReminderStorage.getStateJson(activity)

        @JavascriptInterface
        fun setTask(taskText: String) {
            val clean = taskText.trim()
            if (clean.isEmpty()) return
            ReminderStorage.startTask(activity, clean)
            ReminderReceiver.scheduleAlarm(
                activity,
                ReminderReceiver.DELAY_PROGRESS_MIN,
                ReminderReceiver.ACTION_ASK_PROGRESS
            )
            activity.pushStateToWebView()
        }

        @JavascriptInterface
        fun rateTask(rating: Int, details: String) {
            if (rating >= 5) {
                ReminderStorage.completeCurrentTask(activity)
                ReminderReceiver.scheduleAlarm(
                    activity,
                    ReminderReceiver.DELAY_IDLE_MIN,
                    ReminderReceiver.ACTION_ASK_TASK
                )
            } else {
                if (details.isNotBlank()) {
                    ReminderStorage.appendNote(activity, "Rated $rating/5 — ${details.trim()}")
                } else {
                    ReminderStorage.appendNote(activity, "Rated $rating/5 — still in progress")
                }
                ReminderReceiver.scheduleAlarm(
                    activity,
                    ReminderReceiver.DELAY_PROGRESS_MIN,
                    ReminderReceiver.ACTION_ASK_PROGRESS
                )
            }
            activity.pushStateToWebView()
        }

        @JavascriptInterface
        fun toggleLoop(enabled: Boolean) {
            ReminderStorage.setLoopEnabled(activity, enabled)
            if (enabled) {
                val current = ReminderStorage.getCurrentTask(activity)
                if (current.isEmpty()) {
                    ReminderReceiver.scheduleAlarm(
                        activity,
                        ReminderReceiver.DELAY_IDLE_MIN,
                        ReminderReceiver.ACTION_ASK_TASK
                    )
                } else {
                    ReminderReceiver.scheduleAlarm(
                        activity,
                        ReminderReceiver.DELAY_PROGRESS_MIN,
                        ReminderReceiver.ACTION_ASK_PROGRESS
                    )
                }
            } else {
                ReminderReceiver.cancelAlarms(activity)
            }
            activity.pushStateToWebView()
        }

        @JavascriptInterface
        fun triggerTestNotification() {
            val current = ReminderStorage.getCurrentTask(activity)
            if (current.isEmpty()) {
                ReminderReceiver.showAskTaskNotification(activity)
            } else {
                ReminderReceiver.showAskProgressNotification(activity, current)
            }
        }
    }
}

object ReminderStorage {
    private const val PREFS = "cosmic_reminder_prefs"
    private const val KEY_TASK = "current_task"
    private const val KEY_NOTES = "current_notes"
    private const val KEY_HISTORY = "completed_history"
    private const val KEY_NEXT_AT = "next_trigger_at"
    private const val KEY_NEXT_TYPE = "next_trigger_type"
    private const val KEY_LOOP_ENABLED = "loop_enabled"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getCurrentTask(ctx: Context): String = prefs(ctx).getString(KEY_TASK, "") ?: ""

    fun startTask(ctx: Context, task: String) {
        prefs(ctx).edit()
            .putString(KEY_TASK, task)
            .putString(KEY_NOTES, "[]")
            .putBoolean(KEY_LOOP_ENABLED, true)
            .apply()
    }

    fun appendNote(ctx: Context, note: String) {
        val raw = prefs(ctx).getString(KEY_NOTES, "[]") ?: "[]"
        val arr = JSONArray(raw)
        arr.put(JSONObject().apply {
            put("text", note)
            put("ts", System.currentTimeMillis())
        })
        prefs(ctx).edit().putString(KEY_NOTES, arr.toString()).apply()
    }

    fun completeCurrentTask(ctx: Context) {
        val p = prefs(ctx)
        val task = p.getString(KEY_TASK, "") ?: ""
        if (task.isNotEmpty()) {
            val rawHist = p.getString(KEY_HISTORY, "[]") ?: "[]"
            val hist = JSONArray(rawHist)
            val notes = JSONArray(p.getString(KEY_NOTES, "[]") ?: "[]")
            val entry = JSONObject().apply {
                put("task", task)
                put("notes", notes)
                put("completedAt", System.currentTimeMillis())
            }
            val updated = JSONArray()
            updated.put(entry)
            for (i in 0 until minOf(hist.length(), 49)) {
                updated.put(hist.get(i))
            }
            p.edit()
                .putString(KEY_HISTORY, updated.toString())
                .putString(KEY_TASK, "")
                .putString(KEY_NOTES, "[]")
                .apply()
        }
    }

    fun setNextTrigger(ctx: Context, triggerAtMs: Long, type: String) {
        prefs(ctx).edit()
            .putLong(KEY_NEXT_AT, triggerAtMs)
            .putString(KEY_NEXT_TYPE, type)
            .apply()
    }

    fun getNextTriggerAt(ctx: Context): Long = prefs(ctx).getLong(KEY_NEXT_AT, 0L)

    fun getNextTriggerType(ctx: Context): String = prefs(ctx).getString(KEY_NEXT_TYPE, "") ?: ""

    fun hasPendingAlarm(ctx: Context): Boolean =
        getNextTriggerAt(ctx) > System.currentTimeMillis() && getNextTriggerType(ctx).isNotEmpty()

    fun setLoopEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_LOOP_ENABLED, enabled).apply()
        if (!enabled) {
            setNextTrigger(ctx, 0L, "")
        }
    }

    fun isLoopEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_LOOP_ENABLED, true)

    fun getStateJson(ctx: Context): String {
        val p = prefs(ctx)
        return JSONObject().apply {
            put("currentTask", p.getString(KEY_TASK, "") ?: "")
            put("notes", JSONArray(p.getString(KEY_NOTES, "[]") ?: "[]"))
            put("history", JSONArray(p.getString(KEY_HISTORY, "[]") ?: "[]"))
            put("nextTriggerAt", p.getLong(KEY_NEXT_AT, 0L))
            put("nextTriggerType", p.getString(KEY_NEXT_TYPE, "") ?: "")
            put("loopEnabled", p.getBoolean(KEY_LOOP_ENABLED, true))
        }.toString()
    }
}
