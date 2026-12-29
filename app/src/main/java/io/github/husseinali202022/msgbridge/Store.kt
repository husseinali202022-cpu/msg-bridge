package io.github.husseinali202022.msgbridge

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.github.husseinali202022.msgbridge.core.Source
import io.github.husseinali202022.msgbridge.core.SourceKind
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** تشفير بمفتاح محفوظ في Android Keystore (لا يخرج من الهاتف). */
object Crypto {
    private const val ALIAS = "msgbridge"
    @Synchronized private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build()
        )
        return g.generateKey()
    }

    fun seal(s: String): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        return c.iv + c.doFinal(s.toByteArray(Charsets.UTF_8))
    }

    fun open(b: ByteArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b, 0, 12))
        return String(c.doFinal(b, 12, b.size - 12), Charsets.UTF_8)
    }
}

class Config(context: Context) {
    val p: SharedPreferences = context.applicationContext.getSharedPreferences("config", Context.MODE_PRIVATE)

    var url: String get() = p.getString("url", "") ?: ""; set(v) = p.edit().putString("url", v).apply()
    var deviceCode: String get() = p.getString("code", "") ?: ""; set(v) = p.edit().putString("code", v).apply()
    var deviceName: String get() = p.getString("devname", "") ?: ""; set(v) = p.edit().putString("devname", v).apply()
    val deviceId: String
        get() = p.getString("devid", null) ?: UUID.randomUUID().toString().also { p.edit().putString("devid", it).apply() }

    var token: String
        get() = try { p.getString("token", null)?.let { Crypto.open(Base64.decode(it, Base64.NO_WRAP)) } ?: "" } catch (e: Exception) { "" }
        set(v) = p.edit().putString("token", if (v.isEmpty()) null else Base64.encodeToString(Crypto.seal(v), Base64.NO_WRAP)).apply()

    var wizardDone: Boolean get() = p.getBoolean("wizard", false); set(v) = p.edit().putBoolean("wizard", v).apply()
    var lock: Boolean get() = p.getBoolean("lock", false); set(v) = p.edit().putBoolean("lock", v).apply()
    var blocked: String get() = p.getString("blocked", "") ?: ""; set(v) = p.edit().putString("blocked", v).apply()
    var lastOk: Long get() = p.getLong("lastOk", 0); set(v) = p.edit().putLong("lastOk", v).apply()
    var lastBeat: Long get() = p.getLong("lastBeat", 0); set(v) = p.edit().putLong("lastBeat", v).apply()
    var lastError: String get() = p.getString("lastError", "") ?: ""; set(v) = p.edit().putString("lastError", v).apply()
    var smsScanned: Long get() = p.getLong("smsScanned", 0); set(v) = p.edit().putLong("smsScanned", v).apply()
    val excluded: Int get() = p.getInt("excluded", 0)
    @Synchronized fun countExcluded() = p.edit().putInt("excluded", excluded + 1).apply()

    val configured: Boolean get() = url.isNotEmpty() && p.getString("token", null) != null

    var sources: List<Source>
        get() = parseSources(p.getString("sources", "[]") ?: "[]")
        set(v) = p.edit().putString("sources", sourcesJson(v).toString()).apply()

    companion object {
        fun sourcesJson(list: List<Source>) = JSONArray().apply {
            list.forEach {
                put(JSONObject().put("id", it.id).put("kind", it.kind.name).put("match", it.match).put("sender", it.sender)
                    .put("pkg", it.pkg).put("name", it.name).put("contains", it.contains).put("label", it.label).put("since", it.since))
            }
        }

        fun parseSources(s: String): List<Source> = try {
            val a = JSONArray(s)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                Source(
                    o.optString("id").ifEmpty { UUID.randomUUID().toString().take(8) }, SourceKind.valueOf(o.getString("kind")),
                    o.getString("match"), o.optString("sender"), o.optString("pkg"), o.optString("name"), o.optString("contains"),
                    o.optString("label"), o.optLong("since")
                )
            }
        } catch (e: Exception) { emptyList() }
    }
}

data class Item(val id: Long, val eventId: String, val label: String, val occurred: Long, val sent: Boolean, val sentAt: Long, val error: String, val body: String)

/** الطابور والسجل: نص الرسالة محفوظ مشفّراً. غير المرسلة لا تُحذف أبداً. */
class Outbox private constructor(context: Context) : SQLiteOpenHelper(context, "outbox.db", null, 1) {
    companion object {
        @Volatile private var i: Outbox? = null
        fun get(c: Context): Outbox = i ?: synchronized(this) { i ?: Outbox(c.applicationContext).also { i = it } }
        const val KEEP = 30L * 24 * 3600 * 1000
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE outbox(id INTEGER PRIMARY KEY AUTOINCREMENT, event_id TEXT UNIQUE NOT NULL, label TEXT, occurred INTEGER, " +
                "created INTEGER, sent INTEGER NOT NULL DEFAULT 0, sent_at INTEGER NOT NULL DEFAULT 0, error TEXT NOT NULL DEFAULT '', body BLOB NOT NULL)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}

    fun add(eventId: String, label: String, occurred: Long, body: String): Boolean {
        val v = ContentValues()
        v.put("event_id", eventId); v.put("label", label); v.put("occurred", occurred)
        v.put("created", System.currentTimeMillis()); v.put("body", Crypto.seal(body))
        return writableDatabase.insertWithOnConflict("outbox", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    private fun list(where: String, order: String, limit: Int): List<Item> {
        val out = ArrayList<Item>()
        readableDatabase.rawQuery(
            "SELECT id,event_id,label,occurred,sent,sent_at,error,body FROM outbox WHERE $where ORDER BY $order LIMIT $limit", null
        ).use { c ->
            while (c.moveToNext()) {
                val body = try { Crypto.open(c.getBlob(7)) } catch (e: Exception) { "" }
                out.add(Item(c.getLong(0), c.getString(1), c.getString(2) ?: "", c.getLong(3), c.getInt(4) == 1, c.getLong(5), c.getString(6), body))
            }
        }
        return out
    }

    fun pending(limit: Int = 200) = list("sent=0", "error<>'', id", limit)
    fun recent(limit: Int = 100) = list("1=1", "sent, id DESC", limit)

    private fun count(where: String): Int =
        readableDatabase.rawQuery("SELECT COUNT(*) FROM outbox WHERE $where", null).use { it.moveToFirst(); it.getInt(0) }

    fun pendingCount() = count("sent=0")
    fun sentSince(t: Long) = count("sent=1 AND sent_at>=$t")
    fun oldestPending(): Long = readableDatabase.rawQuery("SELECT MIN(created) FROM outbox WHERE sent=0", null)
        .use { if (it.moveToFirst()) it.getLong(0) else 0 }

    fun markSent(id: Long) {
        writableDatabase.execSQL("UPDATE outbox SET sent=1, sent_at=?, error='' WHERE id=?", arrayOf<Any>(System.currentTimeMillis(), id))
    }

    fun markError(id: Long, e: String) {
        writableDatabase.execSQL("UPDATE outbox SET error=? WHERE id=?", arrayOf<Any>(e, id))
    }

    fun purge() {
        writableDatabase.execSQL("DELETE FROM outbox WHERE sent=1 AND sent_at<?", arrayOf<Any>(System.currentTimeMillis() - KEEP))
    }
}
