package core

import io.github.husseinali202022.msgbridge.core.*
import org.junit.Assert.*
import org.junit.Test

/** عينات بأسماء وهمية فقط. */
class CoreTest {
    @Test fun otpDropped() {
        assertTrue(Otp.hasCode("رمز التحقق 123456"))
        assertTrue(Otp.hasCode("سحب نقدي //كودالسحب 947123"))
        assertTrue(Otp.hasCode("Your OTP is 5555"))
        assertTrue(Otp.hasCode(null, "كلمة المرور الجديدة"))
        assertFalse(Otp.hasCode("الرقم العام 123456 لكم 500 سعودي"))
        assertFalse(Otp.hasCode("كود الشبكة 77"))
        assertFalse(Otp.hasCode("shipping 12"))
    }

    @Test fun cleaning() {
        assertEquals("مجموعة التجربة", Text.chatName("\u200fمجموعة التجربة (3 رسائل)"))
        assertEquals("Test Group", Text.chatName("Test Group (12 messages)"))
        assertEquals("فرع (صنعاء)", Text.chatName("فرع (صنعاء)"))
        assertEquals("مجموعة التجربة" to "مرسل وهمي", Text.splitTitle("مجموعة التجربة (2 رسائل): مرسل وهمي"))
        assertEquals("اسم وحده" to "", Text.splitTitle("اسم وحده"))
    }

    private val sources = listOf(
        Source("1", SourceKind.SMS, "W.Test", name = ""),
        Source("2", SourceKind.SMS, "Wallet", contains = "رص:"),
        Source("3", SourceKind.APP, "com.example.wallet"),
        Source("4", SourceKind.WHATSAPP, "مجموعة التجربة", sender = "مرسل وهمي", pkg = "com.whatsapp.w4b", name = "wa-test")
    )

    @Test fun matching() {
        assertEquals("1", Match.sms(sources, "w.test", "x")?.id)
        assertNull(Match.sms(sources, "Other", "x"))
        assertNull(Match.sms(sources, "Wallet", "بلا رصيد"))
        assertEquals("2", Match.sms(sources, "Wallet", "أضيف 5 رص:10")?.id)
        assertEquals("3", Match.app(sources, "com.example.wallet", "t", "b")?.id)
        assertNull(Match.app(sources, "com.example.other", "t", "b"))
        assertNull(Match.app(listOf(Source("9", SourceKind.APP, "com.whatsapp.w4b")), "com.whatsapp.w4b", "t", "b"))
        assertEquals("4", Match.whatsapp(sources, "com.whatsapp.w4b", "مجموعة التجربة (2 رسائل)", "مرسل وهمي", "نص")?.id)
        assertNull(Match.whatsapp(sources, "com.whatsapp.w4b", "مجموعة التجربة", "شخص آخر", "نص"))
        assertNull(Match.whatsapp(sources, "com.whatsapp.w4b", "محادثة خاصة", "مرسل وهمي", "نص"))
        assertNull(Match.whatsapp(sources, "com.whatsapp", "مجموعة التجربة", "مرسل وهمي", "نص"))
    }

    @Test fun ids() {
        val a = Ids.eventId("android", "W.Test", 1_800_000_000_123, "نص ")
        assertEquals(a, Ids.eventId("android", "w.test", 1_800_000_000_999, "نص"))
        assertNotEquals(a, Ids.eventId("android", "W.Test", 1_800_000_001_000, "نص"))
        assertEquals(64, a.length)
        assertEquals("1970-01-01T00:00:00Z", Ids.iso(0))
    }

    @Test fun payload() {
        val p = Payload.build("e", "d", "", "sms", "1", 0, "android", "SMS", null, "W.Test", "سطر\n\"اقتباس\"\\")
        assertTrue(p.contains("\"text\":\"سطر\\n\\\"اقتباس\\\"\\\\\""))
        assertFalse(p.contains("\"title\""))
        assertEquals("notif", "notif")
    }

    @Test fun urls() {
        assertEquals("https://example.test/hook/notif", Server.hookUrl(" example.test/ "))
        assertEquals("https://example.test/a/hook/notif", Server.hookUrl("https://example.test/a/hook/notif"))
        assertNull(Server.hookUrl("http://example.test"))
        assertEquals("http://10.0.2.2:8080/hook/notif", Server.hookUrl("http://10.0.2.2:8080", true))
        assertNull(Server.hookUrl(""))
    }
}
