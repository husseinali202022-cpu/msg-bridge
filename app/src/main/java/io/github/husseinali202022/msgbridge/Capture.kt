package io.github.husseinali202022.msgbridge

import android.Manifest
import android.app.Notification
import android.app.Person
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import io.github.husseinali202022.msgbridge.core.*
import java.util.concurrent.Executors

/** كل الالتقاط يمر من هنا على خيط واحد. */
object Capture {
    val io = Executors.newSingleThreadExecutor()

    private fun put(c: Context, s: Source, type: String, time: Long, senderKey: String, title: String?, sender: String?, text: String): Boolean {
        val cfg = Config(c)
        if (Otp.hasCode(text, title)) { cfg.countExcluded(); return false }
        val source = if (s.kind == SourceKind.SMS) "android" else s.sourceName()
        val smsSender = sender?.let { if (s.name.isNotBlank() && s.kind == SourceKind.SMS) s.name else it }
        val id = Ids.eventId(s.sourceName() + "|" + type, senderKey, time, text)
        val body = Payload.build(
            id, cfg.deviceId, cfg.deviceCode, type, s.id, time, source,
            s.label.ifBlank { s.match }, title, smsSender, text
        )
        return Outbox.get(c).add(id, s.label.ifBlank { s.match }, time, body)
    }

    fun sms(c: Context, from: String, text: String, time: Long): Boolean {
        val s = Match.sms(Config(c).sources, from, text) ?: return false
        return put(c, s, "sms", time, from, null, Text.clean(from), text)
    }

    /** يقرأ صندوق الرسائل للمرسلين المسجَّلين فقط (استدراك الفائت، أو جلب القديم من تاريخ يختاره المستخدم). */
    fun scanSms(c: Context, from: Long? = null): Int {
        if (c.checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return 0
        val cfg = Config(c)
        val sources = cfg.sources.filter { it.kind == SourceKind.SMS }
        if (sources.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val start = from ?: maxOf(cfg.smsScanned - 2L * 24 * 3600 * 1000, sources.minOf { it.since })
        var added = 0
        c.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI, arrayOf("address", "body", "date", "date_sent"),
            "date>=?", arrayOf(start.toString()), "date ASC"
        )?.use { q ->
            while (q.moveToNext()) {
                val address = q.getString(0) ?: continue
                val body = q.getString(1) ?: continue
                val date = q.getLong(2)
                val sent = q.getLong(3)
                val s = Match.sms(sources, address, body) ?: continue
                if (from == null && date < s.since) continue
                if (sms(c, address, body, if (sent > 0) sent else date)) added++
            }
        }
        if (from == null) cfg.smsScanned = now
        return added
    }

    fun notification(c: Context, sbn: StatusBarNotification): Int {
        val sources = Config(c).sources.filter {
            (it.kind == SourceKind.APP && it.match == sbn.packageName && sbn.packageName !in Match.CHAT_APPS) || (it.kind == SourceKind.WHATSAPP && it.pkg == sbn.packageName)
        }
        if (sources.isEmpty()) return 0
        val n = sbn.notification
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0 || n.flags and Notification.FLAG_ONGOING_EVENT != 0) return 0
        val e = n.extras
        val title = Text.clean(e.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        val conversation = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
        val time = if (n.`when` > 0) n.`when` else sbn.postTime
        var added = 0
        val messages = messagesOf(e)

        if (sources.first().kind == SourceKind.WHATSAPP) {
            val (chat, titleSender) =
                if (conversation != null) Text.chatName(conversation) to "" else Text.splitTitle(title)
            if (messages.isNotEmpty()) {
                for (m in messages) {
                    val sender = m.sender.ifBlank { titleSender }
                    if (sender.isBlank()) continue          // رسالة صاحب الهاتف نفسه
                    val s = Match.whatsapp(sources, sbn.packageName, chat, sender, m.text) ?: continue
                    val full = if (Text.same(chat, sender)) chat else "$chat : $sender"
                    if (put(c, s, "notification", if (m.time > 0) m.time else time, sender, full, null, m.text)) added++
                }
            } else {
                val text = textOf(e)
                val sender = titleSender.ifBlank { chat }
                val s = Match.whatsapp(sources, sbn.packageName, chat, sender, text)
                if (s != null && text.isNotBlank() && put(c, s, "notification", time, sender, title, null, text)) added++
            }
            return added
        }

        if (messages.isNotEmpty()) {
            for (m in messages) {
                val s = Match.app(sources, sbn.packageName, title, m.text) ?: continue
                val t = listOf(Text.clean(conversation), m.sender).filter { it.isNotBlank() }.joinToString(" : ").ifBlank { title }
                if (put(c, s, "notification", if (m.time > 0) m.time else time, m.sender, t, null, m.text)) added++
            }
        } else {
            val text = textOf(e)
            val s = Match.app(sources, sbn.packageName, title, text)
            if (s != null && (text.isNotBlank() || title.isNotBlank()) && put(c, s, "notification", time, title, title, null, text)) added++
        }
        return added
    }

    data class Msg(val sender: String, val text: String, val time: Long)

    @Suppress("DEPRECATION")
    private fun messagesOf(e: Bundle): List<Msg> {
        val a = e.getParcelableArray(Notification.EXTRA_MESSAGES) ?: return emptyList()
        return a.mapNotNull { p ->
            val b = p as? Bundle ?: return@mapNotNull null
            val text = b.getCharSequence("text")?.toString() ?: return@mapNotNull null
            var sender = b.getCharSequence("sender")?.toString()
            if (sender == null && Build.VERSION.SDK_INT >= 28) sender = (b.get("sender_person") as? Person)?.name?.toString()
            Msg(Text.clean(sender), text, b.getLong("time"))
        }
    }

    private fun textOf(e: Bundle): String =
        e.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
            ?: e.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n") ?: ""
}

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return
        val from = parts[0].originatingAddress ?: return
        val text = parts.joinToString("") { it.messageBody ?: "" }
        val time = parts[0].timestampMillis
        val app = context.applicationContext
        val done = goAsync()
        Capture.io.execute {
            try {
                if (Capture.sms(app, from, text, time)) Jobs.sendSoon(app)
            } finally {
                Sender.flush(app) { done.finish() }
            }
        }
    }
}

class NotifListener : NotificationListenerService() {
    companion object {
        @Volatile var instance: NotifListener? = null
    }

    override fun onListenerConnected() {
        instance = this
        Jobs.ensure(applicationContext)
        rescan()
    }

    override fun onListenerDisconnected() { instance = null }

    fun rescan() {
        val list = try { activeNotifications } catch (e: Exception) { null } ?: return
        val app = applicationContext
        Capture.io.execute {
            var added = 0
            list.forEach { added += Capture.notification(app, it) }
            if (added > 0) Sender.flush(app)
        }
    }

    /** محادثات ظاهرة الآن في تطبيق واتساب (لاختيار المصدر). */
    fun chats(pkg: String): List<Pair<String, String>> {
        val out = LinkedHashSet<Pair<String, String>>()
        val list = try { activeNotifications } catch (e: Exception) { null } ?: return emptyList()
        list.filter { it.packageName == pkg && it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }.forEach { sbn ->
            val e = sbn.notification.extras
            val conversation = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()
            val (chat, titleSender) = if (conversation != null) Text.chatName(conversation) to "" else
                Text.splitTitle(e.getCharSequence(Notification.EXTRA_TITLE)?.toString())
            @Suppress("DEPRECATION") val messages = e.getParcelableArray(Notification.EXTRA_MESSAGES)
            val senders = messages?.mapNotNull {
                val b = it as? Bundle
                var s = b?.getCharSequence("sender")?.toString()
                if (s == null && Build.VERSION.SDK_INT >= 28) @Suppress("DEPRECATION") { s = (b?.get("sender_person") as? Person)?.name?.toString() }
                s?.let(Text::clean)
            }.orEmpty().ifEmpty { listOf(titleSender) }
            if (chat.isNotBlank()) senders.forEach { out.add(chat to it) }
        }
        return out.toList()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val app = applicationContext
        Capture.io.execute { if (Capture.notification(app, sbn) > 0) Sender.flush(app) }
    }
}
