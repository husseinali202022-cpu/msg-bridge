package io.github.husseinali202022.msgbridge.core

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** منطق خالص بلا أندرويد: الرموز، المطابقة، رقم الحدث، صيغة الإرسال. */

/** رسائل رموز التحقق والسحب: تُرمى على الهاتف قبل الحفظ (الكلمات نفسها التي يرميها الخادم). */
object Otp {
    private val KEY = Regex(
        "كود\\s*ال?سحب|كودالسحب|كود\\s*ال?ت[اأ]كيد|رمز\\s*ال?تحقق|رمز\\s*ال?ت[اأ]كيد|رمز\\s*ال?دخول|رمز\\s*ال?سحب|رمز\\s*ال?مرور" +
            "|الرقم\\s*السري|كلمة\\s*(?:المرور|السر)" +
            "|(?<![A-Za-z])(?:OTP|PIN)(?![A-Za-z])|verification\\s*code|one[-\\s]?time\\s*(?:password|code)",
        RegexOption.IGNORE_CASE
    )
    fun hasCode(vararg texts: String?): Boolean = texts.any { it != null && KEY.containsMatchIn(it) }
}

object Text {
    private val MARKS = Regex("[\\u200e\\u200f\\u202a-\\u202e\\u2066-\\u2069\\u061c]")
    /** يحذف علامات الاتجاه الخفية والمسافات الزائدة. */
    fun clean(s: String?): String = (s ?: "").replace(MARKS, "").replace(Regex("\\s+"), " ").trim()
    fun same(a: String?, b: String?): Boolean = clean(a).equals(clean(b), ignoreCase = true)

    private val COUNT = Regex("\\s*\\((?:\\d+|[٠-٩]+)\\s*[^)]*(?:رسال|رسائل|message)[^)]*\\)$", RegexOption.IGNORE_CASE)
    fun chatName(s: String?): String = clean(s).replace(COUNT, "").trim()

    /** اسم المحادثة والمرسل من إشعار واتساب حين لا يعطي النظام اسم المحادثة منفصلاً: «المجموعة (3 رسائل): المرسل». */
    fun splitTitle(title: String?): Pair<String, String> {
        val t = clean(title)
        val i = t.lastIndexOf(": ")
        return if (i < 0) chatName(t) to "" else chatName(t.substring(0, i)) to t.substring(i + 2).trim()
    }
}

enum class SourceKind { SMS, APP, WHATSAPP }

/** مصدر واحد يختاره المستخدم. name = الاسم الذي يُرسل في source (يطابق قاعدة النظام). */
data class Source(
    val id: String,
    val kind: SourceKind,
    val match: String,          // مرسل SMS، أو اسم الحزمة، أو اسم محادثة واتساب
    val sender: String = "",    // واتساب: المرسل داخل المجموعة (فارغ = الكل)
    val pkg: String = "",       // واتساب: حزمة التطبيق
    val name: String = "",
    val contains: String = "",
    val label: String = "",
    val since: Long = 0L
) {
    fun sourceName(): String = name.ifBlank { if (kind == SourceKind.SMS) "android" else match }
}

object Match {
    /** تطبيقا واتساب لا يُضافان مصدر «إشعارات تطبيق»: ذلك يرسل كل المحادثات الخاصة. لهما مصدر «محادثة» وحده. */
    val CHAT_APPS = setOf("com.whatsapp", "com.whatsapp.w4b")
    fun passes(s: Source, text: String): Boolean = s.contains.isBlank() || Text.clean(text).contains(Text.clean(s.contains), ignoreCase = true)
    fun sms(sources: List<Source>, from: String, text: String): Source? =
        sources.firstOrNull { it.kind == SourceKind.SMS && Text.same(it.match, from) && passes(it, text) }
    fun app(sources: List<Source>, pkg: String, title: String, text: String): Source? =
        if (pkg in CHAT_APPS) null else sources.firstOrNull { it.kind == SourceKind.APP && it.match == pkg && passes(it, "$title\n$text") }
    fun whatsapp(sources: List<Source>, pkg: String, chat: String, sender: String, text: String): Source? =
        sources.firstOrNull {
            it.kind == SourceKind.WHATSAPP && it.pkg == pkg && Text.same(it.match, Text.chatName(chat)) &&
                (it.sender.isBlank() || Text.same(it.sender, sender)) && passes(it, text)
        }
}

object Ids {
    /** رقم ثابت من المصدر والمرسل ووقت الرسالة (بالثانية) ونصها: الإعادة لا تُكرَّر. */
    fun eventId(source: String, sender: String, timeMillis: Long, text: String): String {
        val raw = listOf(source, Text.clean(sender).lowercase(Locale.ROOT), (timeMillis / 1000).toString(), text.trim()).joinToString("\u001f")
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    fun iso(timeMillis: Long): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date(timeMillis))
    }
}

object Payload {
    const val MAX_TEXT = 2000

    fun quote(s: String): String = buildString {
        append('"')
        for (c in s) when (c) {
            '"' -> append("\\\""); '\\' -> append("\\\\"); '\n' -> append("\\n"); '\r' -> append("\\r"); '\t' -> append("\\t")
            else -> if (c < ' ' || c == '\u2028' || c == '\u2029') append("\\u%04x".format(c.code)) else append(c)
        }
        append('"')
    }

    /** صيغة Message487 التي يقبلها الخادم كما هي. */
    fun build(
        eventId: String, deviceId: String, deviceCode: String, type: String, channelId: String, time: Long,
        source: String, sourceName: String, title: String?, sender: String?, text: String
    ): String {
        val f = ArrayList<Pair<String, String>>()
        fun add(k: String, v: String?) { if (v != null) f.add(k to quote(v)) }
        f.add("schema_version" to "1")
        add("event_id", eventId); add("device_id", deviceId); add("device_code", deviceCode); add("message_type", type)
        add("channel_id", channelId); add("occurred_at", Ids.iso(time)); add("source", source); add("source_name", sourceName)
        add("title", title); add("sender", sender); add("text", text.take(MAX_TEXT))
        return f.joinToString(",", "{", "}") { quote(it.first) + ":" + it.second }
    }
}

object Server {
    /** عنوان الخادم كما يكتبه المستخدم ← عنوان الاستقبال. https فقط (http للتجربة المحلية في نسخة الاختبار). */
    fun hookUrl(input: String, allowHttp: Boolean = false): String? {
        var s = input.trim().trimEnd('/')
        if (s.isEmpty() || s.any { it.isWhitespace() }) return null
        if (!s.contains("://")) s = "https://$s"
        val ok = s.startsWith("https://", true) || (allowHttp && s.startsWith("http://", true))
        if (!ok || s.substringAfter("://").substringBefore('/').isEmpty()) return null
        return if (s.substringAfter("://").contains('/')) s else "$s/hook/notif"
    }
}
