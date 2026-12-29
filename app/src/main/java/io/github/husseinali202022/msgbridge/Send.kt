package io.github.husseinali202022.msgbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import io.github.husseinali202022.msgbridge.core.Payload
import io.github.husseinali202022.msgbridge.core.Server
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

enum class Result { OK, NO_ACK, AUTH, THROTTLED, OFFLINE, SERVER }

object Sender {
    private val net = Executors.newSingleThreadExecutor()

    fun post(cfg: Config, body: String, eventId: String): Pair<Result, String> {
        val url = Server.hookUrl(cfg.url, BuildConfig.DEBUG) ?: return Result.OFFLINE to "عنوان الخادم غير صالح"
        var h: HttpURLConnection? = null
        return try {
            h = URL(url).openConnection() as HttpURLConnection
            h.requestMethod = "POST"; h.connectTimeout = 15000; h.readTimeout = 20000; h.instanceFollowRedirects = false; h.doOutput = true
            h.setRequestProperty("Authorization", "Bearer " + cfg.token)
            h.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            h.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = h.responseCode
            when {
                code == 200 -> {
                    val r = h.inputStream.bufferedReader().use { it.readText().take(4000) }
                    val j = try { JSONObject(r) } catch (e: Exception) { null }
                    if (j?.optString("status") == "accepted" && j.optString("event_id") == eventId) Result.OK to ""
                    else Result.NO_ACK to "وصل الخادم ولم يؤكد الاستلام (هل للمرسل قاعدة في النظام؟)"
                }
                code == 401 || code == 403 -> Result.AUTH to "الخادم رفض المفتاح ($code)"
                code == 429 -> Result.THROTTLED to "الخادم أقفل العنوان مؤقتاً (429)"
                else -> Result.SERVER to "رد الخادم $code"
            }
        } catch (e: Exception) {
            Result.OFFLINE to "لا اتصال بالخادم"
        } finally {
            h?.disconnect()
        }
    }

    /** يرسل المنتظر. يعيد true إن بقي ما يستحق إعادة المحاولة قريباً. */
    @Synchronized fun flushNow(c: Context): Boolean {
        val cfg = Config(c)
        if (!cfg.configured || cfg.blocked.isNotEmpty()) return false
        val box = Outbox.get(c)
        for (item in box.pending()) {
            if (item.body.isEmpty()) { box.markError(item.id, "تعذّر فك التشفير"); continue }
            val (r, why) = post(cfg, item.body, item.eventId)
            when (r) {
                Result.OK -> { box.markSent(item.id); cfg.lastOk = System.currentTimeMillis(); cfg.lastError = "" }
                Result.NO_ACK -> { box.markError(item.id, why); cfg.lastOk = System.currentTimeMillis(); cfg.lastError = why }
                Result.AUTH -> { cfg.blocked = why; cfg.lastError = why; Alerts.check(c); return false }
                else -> { box.markError(item.id, why); cfg.lastError = why; return true }
            }
        }
        return false
    }

    fun flush(c: Context, done: (() -> Unit)? = null) {
        val app = c.applicationContext
        net.execute {
            try { if (flushNow(app)) Jobs.retry(app) } finally { done?.invoke() }
        }
    }

    /** رسالة تجربة: لا تُحفظ في النظام وتحدّث «آخر وصول» فقط. */
    fun test(c: Context): Pair<Result, String> {
        val cfg = Config(c)
        val id = UUID.randomUUID().toString()
        val body = Payload.build(id, cfg.deviceId, cfg.deviceCode, "test", "test", System.currentTimeMillis(), "msgbridge", "جسر الرسائل", "نبضة", null, "نبضة")
        val r = post(cfg, body, id)
        if (r.first == Result.OK) { cfg.lastOk = System.currentTimeMillis(); cfg.lastBeat = cfg.lastOk; cfg.blocked = ""; cfg.lastError = "" }
        return r
    }

    fun sweep(c: Context): Boolean {
        val cfg = Config(c)
        try { Capture.io.submit { Capture.scanSms(c) }.get() } catch (e: Exception) {}
        val again = flushNow(c)
        if (cfg.configured && cfg.blocked.isEmpty() && System.currentTimeMillis() - cfg.lastBeat >= 29 * 60 * 1000) {
            val (r, why) = test(c)
            if (r == Result.AUTH) { cfg.blocked = why }
            if (r != Result.OK) cfg.lastError = why
        }
        NotifListener.instance?.rescan()
        Outbox.get(c).purge()
        Alerts.check(c)
        return again
    }
}

object Jobs {
    private const val SWEEP = 1
    private const val RETRY = 2

    private fun info(c: Context, id: Int) = JobInfo.Builder(id, ComponentName(c, SendJob::class.java))

    fun ensure(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java)
        if (js.getPendingJob(SWEEP) == null) js.schedule(info(c, SWEEP).setPeriodic(15 * 60 * 1000L).setPersisted(true).build())
    }

    fun retry(c: Context) {
        val js = c.getSystemService(JobScheduler::class.java)
        if (js.getPendingJob(RETRY) == null) js.schedule(
            info(c, RETRY).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(30_000)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build()
        )
    }

    /** شبكة أمان: إن أُغلق التطبيق قبل الإرسال الفوري. */
    fun sendSoon(c: Context) = retry(c)
}

class SendJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        Thread {
            val again = try {
                if (params.jobId == 1) { if (Sender.sweep(app)) Jobs.retry(app); false } else Sender.flushNow(app)
            } catch (e: Exception) { true }
            jobFinished(params, again && params.jobId != 1)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Jobs.ensure(context)
        Jobs.retry(context)
    }
}

/** تنبيه على الهاتف للمشاكل فقط. */
object Alerts {
    private const val CHANNEL = "problems"
    const val SILENCE = 3L * 3600 * 1000

    fun listenerEnabled(c: Context): Boolean =
        (Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners") ?: "")
            .split(':').any { it.startsWith(c.packageName + "/") }

    fun problems(c: Context): List<String> {
        val cfg = Config(c)
        if (!cfg.configured) return emptyList()
        val out = ArrayList<String>()
        val now = System.currentTimeMillis()
        if (cfg.blocked.isNotEmpty()) out.add(c.getString(R.string.problem_blocked, cfg.blocked))
        if (Needs.sms(cfg) && !Needs.smsGranted(c)) out.add(c.getString(R.string.problem_sms))
        if (Needs.notifications(cfg) && !listenerEnabled(c)) out.add(c.getString(R.string.problem_listener))
        val old = Outbox.get(c).oldestPending()
        if (old > 0 && now - old > SILENCE) out.add(c.getString(R.string.problem_stuck))
        if (cfg.lastOk > 0 && now - cfg.lastOk > SILENCE) out.add(c.getString(R.string.problem_silent))
        return out
    }

    fun check(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        val p = problems(c)
        if (p.isEmpty()) { nm.cancel(1); return }
        nm.createNotificationChannel(NotificationChannel(CHANNEL, c.getString(R.string.channel_problems), NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(
            1, Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_stat).setContentTitle(c.getString(R.string.app_name))
                .setContentText(p.first()).setStyle(Notification.BigTextStyle().bigText(p.joinToString("\n")))
                .setContentIntent(open).setOnlyAlertOnce(true).build()
        )
    }
}

object Needs {
    fun sms(cfg: Config) = cfg.sources.any { it.kind == io.github.husseinali202022.msgbridge.core.SourceKind.SMS }
    fun notifications(cfg: Config) = cfg.sources.any { it.kind != io.github.husseinali202022.msgbridge.core.SourceKind.SMS }
    fun smsGranted(c: Context) =
        c.checkSelfPermission(android.Manifest.permission.RECEIVE_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
            c.checkSelfPermission(android.Manifest.permission.READ_SMS) == android.content.pm.PackageManager.PERMISSION_GRANTED
}
