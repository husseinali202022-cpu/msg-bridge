package io.github.husseinali202022.msgbridge

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import io.github.husseinali202022.msgbridge.core.Match
import io.github.husseinali202022.msgbridge.core.Server
import io.github.husseinali202022.msgbridge.core.Source
import io.github.husseinali202022.msgbridge.core.SourceKind
import io.github.husseinali202022.msgbridge.core.Text
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/** أربع شاشات (الحالة، المصادر، السجل، الإعدادات) ومعالج أول تشغيل. عمود واحد بلا تمرير أفقي. */
class MainActivity : Activity() {
    private lateinit var cfg: Config
    private lateinit var body: LinearLayout
    private lateinit var tabs: LinearLayout
    private var screen = 0
    private var step = 0
    private var unlocked = false
    private var wanted = 0

    private val green = Color.parseColor("#0B6E4F")
    private val red = Color.parseColor("#B3261E")
    private val amber = Color.parseColor("#8A5A00")

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        screen = savedInstanceState?.getInt("screen") ?: intent.getIntExtra("screen", 0)
        step = savedInstanceState?.getInt("step") ?: 0
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL; fitsSystemWindows = true }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(24)) }
        val scroll = ScrollView(this).apply { addView(body) }
        tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(tabs, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setContentView(root)
        Jobs.ensure(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("screen", screen); outState.putInt("step", step)
    }

    override fun onResume() {
        super.onResume()
        render()
        // بعد الإرسال تُحدَّث شاشة الحالة حتى لا تبقى أرقام قديمة
        Sender.flush(this) { runOnUiThread { if (cfg.wizardDone && screen == 0 && !isDestroyed) render() } }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) unlocked = false
    }

    // ───────── أدوات الرسم
    private fun text(s: CharSequence, size: Float = 15f, color: Int? = null, bold: Boolean = false, into: LinearLayout = body): TextView {
        val t = TextView(this)
        t.text = s; t.textSize = size
        t.textDirection = View.TEXT_DIRECTION_ANY_RTL
        if (color != null) t.setTextColor(color)
        if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
        t.setPadding(0, dp(4), 0, dp(4))
        into.addView(t)
        return t
    }

    private fun title(res: Int) = text(getString(res), 21f, green, true)

    private fun button(label: CharSequence, into: LinearLayout = body, action: () -> Unit): Button {
        val b = Button(this)
        b.text = label; b.isAllCaps = false
        b.setOnClickListener { action() }
        into.addView(b, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return b
    }

    private fun card(): LinearLayout {
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        c.background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setStroke(dp(1), Color.LTGRAY) }
        body.addView(c, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        return c
    }

    private fun field(hint: Int, value: String = "", type: Int = InputType.TYPE_CLASS_TEXT, into: LinearLayout = body): EditText {
        text(getString(hint), 13f, into = into)
        val e = EditText(this)
        e.setText(value); e.inputType = type
        if (type and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_URI ||
            type and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_PASSWORD) e.textDirection = View.TEXT_DIRECTION_LTR
        into.addView(e, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return e
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun time(t: Long) = if (t <= 0) "—" else SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(t))

    private fun render() {
        body.removeAllViews(); tabs.removeAllViews()
        if (!cfg.wizardDone) { wizard(); return }
        listOf(R.string.tab_status, R.string.tab_sources, R.string.tab_log, R.string.tab_settings).forEachIndexed { i, res ->
            val b = Button(this, null, android.R.attr.borderlessButtonStyle)
            b.text = getString(res); b.isAllCaps = false; b.textSize = 13f; b.maxLines = 1
            b.setTextColor(if (i == screen) green else Color.GRAY)
            if (i == screen) b.setTypeface(b.typeface, Typeface.BOLD)
            b.setOnClickListener { open(i) }
            tabs.addView(b, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        when (screen) { 0 -> status(); 1 -> sources(); 2 -> log(); else -> settings() }
    }

    private fun open(i: Int) {
        if (cfg.lock && i >= 2 && !unlocked) { wanted = i; askLock(2) } else { screen = i; render() }
    }

    @Suppress("DEPRECATION")
    private fun askLock(request: Int): Boolean {
        val k = getSystemService(KeyguardManager::class.java)
        val i = if (k.isDeviceSecure) k.createConfirmDeviceCredentialIntent(getString(R.string.app_name), getString(R.string.lock_prompt)) else null
        if (i == null) { toast(getString(R.string.no_device_lock)); return false }
        startActivityForResult(i, request)
        return true
    }

    @Deprecated("framework")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode != RESULT_OK) return
        if (requestCode == 2) { unlocked = true; screen = wanted }
        if (requestCode == 3) { cfg.lock = false; toast(getString(R.string.lock_off)) }
        render()
    }

    // ───────── الحالة
    private fun status() {
        title(R.string.tab_status)
        val problems = Alerts.problems(this)
        val c = card()
        if (problems.isEmpty()) text(getString(R.string.all_good), 18f, green, true, c)
        else problems.forEach { text("• $it", 15f, red, into = c) }
        if (cfg.lastError.isNotEmpty()) text(cfg.lastError, 13f, amber, into = c)

        val box = Outbox.get(this)
        val day = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val n = card()
        text(getString(R.string.stat_last, time(cfg.lastOk)), into = n)
        text(getString(R.string.stat_pending, box.pendingCount()), into = n)
        text(getString(R.string.stat_today, box.sentSince(day)), into = n)
        text(getString(R.string.stat_excluded, cfg.excluded), into = n)

        button(getString(R.string.send_now)) {
            cfg.blocked = ""
            Capture.io.execute { Capture.scanSms(this) }
            NotifListener.instance?.rescan()
            Capture.io.execute { Sender.flush(this) { runOnUiThread { render() } } }
        }
        button(getString(R.string.test_connection)) { runTest() }
        permissions()
    }

    private fun runTest(after: (() -> Unit)? = null) {
        toast(getString(R.string.testing))
        Thread {
            val (r, why) = Sender.test(this)
            runOnUiThread {
                if (r == Result.OK) { toast(getString(R.string.test_ok)); after?.invoke() ?: render() }
                else { toast(why); if (after == null) render() }
            }
        }.start()
    }

    private fun permissions() {
        fun row(ok: Boolean, label: Int, action: () -> Unit) {
            val c = card()
            text((if (ok) "✓ " else "✗ ") + getString(label), 15f, if (ok) green else red, into = c)
            if (!ok) button(getString(R.string.fix), c) { action() }
        }
        if (Needs.sms(cfg)) row(Needs.smsGranted(this), R.string.perm_sms) {
            requestPermissions(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS), 1)
        }
        if (Needs.notifications(cfg)) row(Alerts.listenerEnabled(this), R.string.perm_listener) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        if (Build.VERSION.SDK_INT >= 33) row(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED, R.string.perm_alerts) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        row(getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName), R.string.perm_battery) { battery() }
        if ((Needs.sms(cfg) && !Needs.smsGranted(this)) || (Needs.notifications(cfg) && !Alerts.listenerEnabled(this))) {
            text(getString(R.string.restricted_help), 13f, amber)
            button(getString(R.string.app_page)) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
        }
    }

    @SuppressLint("BatteryLife")
    private fun battery() {
        try { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))) }
        catch (e: Exception) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (grantResults.any { it != PackageManager.PERMISSION_GRANTED }) {
            // رفض نهائي: افتح صفحة التطبيق ليمنح الإذن منها
            if (permissions.any { !shouldShowRequestPermissionRationale(it) }) toast(getString(R.string.restricted_help))
        } else if (permissions.contains(Manifest.permission.READ_SMS)) Capture.io.execute { Capture.scanSms(this) }
        render()
    }

    // ───────── المصادر
    private fun sources() {
        title(R.string.tab_sources)
        val list = cfg.sources
        if (list.isEmpty()) text(getString(R.string.no_sources), color = amber)
        list.forEach { s ->
            val c = card()
            text(s.label.ifBlank { s.match }, 17f, bold = true, into = c)
            val kind = getString(when (s.kind) { SourceKind.SMS -> R.string.kind_sms; SourceKind.APP -> R.string.kind_app; SourceKind.WHATSAPP -> R.string.kind_wa })
            var d = "$kind — ${s.match}"
            if (s.sender.isNotBlank()) d += "\n" + getString(R.string.f_sender_wa) + ": " + s.sender
            if (s.contains.isNotBlank()) d += "\n" + getString(R.string.f_contains) + ": " + s.contains
            d += "\n" + getString(R.string.server_rule, if (s.kind == SourceKind.SMS) s.name.ifBlank { s.match } else s.sourceName())
            text(d, 13f, into = c)
            button(getString(R.string.edit), c) { edit(s) }
            button(getString(R.string.delete), c) {
                AlertDialog.Builder(this).setMessage(getString(R.string.delete_source, s.label.ifBlank { s.match }))
                    .setPositiveButton(R.string.delete) { _, _ -> cfg.sources = cfg.sources.filter { it.id != s.id }; render() }
                    .setNegativeButton(R.string.cancel, null).show()
            }
        }
        button(getString(R.string.add_sms)) { edit(blank(SourceKind.SMS)) }
        button(getString(R.string.add_app)) { pickApp() }
        button(getString(R.string.add_wa)) { pickChat() }
        if (list.any { it.kind == SourceKind.SMS }) button(getString(R.string.import_old)) { importOld() }
    }

    private fun blank(k: SourceKind, match: String = "", sender: String = "", pkg: String = "", label: String = "", name: String = "") =
        Source(UUID.randomUUID().toString().take(8), k, match, sender, pkg, name, "", label, System.currentTimeMillis())

    private fun edit(s: Source) {
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL; setPadding(dp(20), dp(8), dp(20), 0) }
        val label = field(R.string.f_label, s.label, into = v)
        val match = field(when (s.kind) { SourceKind.SMS -> R.string.f_sender_sms; SourceKind.APP -> R.string.f_package; SourceKind.WHATSAPP -> R.string.f_chat }, s.match, into = v)
        val sender = if (s.kind == SourceKind.WHATSAPP) field(R.string.f_sender_wa, s.sender, into = v) else null
        val name = if (s.kind != SourceKind.SMS) field(R.string.f_name, s.name.ifBlank { if (s.kind == SourceKind.WHATSAPP) "wa-1" else "" }, into = v) else null
        val contains = field(R.string.f_contains, s.contains, into = v)
        AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(v) })
            .setPositiveButton(R.string.save) { _, _ ->
                val m = match.text.toString().trim()
                if (m.isEmpty() || m.contains('*')) { toast(getString(R.string.bad_match)); return@setPositiveButton }
                if (s.kind == SourceKind.APP && m in Match.CHAT_APPS) { toast(getString(R.string.use_chat_source)); return@setPositiveButton }
                val n = s.copy(
                    match = m, label = label.text.toString().trim(), sender = sender?.text?.toString()?.trim() ?: "",
                    name = name?.text?.toString()?.trim()?.take(80) ?: "", contains = contains.text.toString().trim()
                )
                cfg.sources = cfg.sources.filter { it.id != n.id } + n
                NotifListener.instance?.rescan()
                render()
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun pickApp() {
        val pm = packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .filter { it.second != packageName && it.second !in Match.CHAT_APPS }.distinctBy { it.second }.sortedBy { it.first.lowercase() }
        val names = apps.map { "${it.first}\n${it.second}" } + getString(R.string.type_manually)
        AlertDialog.Builder(this).setTitle(R.string.add_app).setItems(names.toTypedArray()) { _, i ->
            if (i < apps.size) edit(blank(SourceKind.APP, apps[i].second, label = apps[i].first)) else edit(blank(SourceKind.APP))
        }.show()
    }

    private fun pickChat() {
        val found = ArrayList<Triple<String, String, String>>()
        listOf("com.whatsapp.w4b", "com.whatsapp").forEach { pkg ->
            NotifListener.instance?.chats(pkg)?.forEach { found.add(Triple(pkg, it.first, it.second)) }
        }
        val items = found.map { "${it.second}\n${it.third}" + if (it.first.endsWith("w4b")) "  (Business)" else "" } +
            listOf(getString(R.string.manual_business), getString(R.string.manual_normal))
        val b = AlertDialog.Builder(this).setTitle(if (found.isEmpty()) R.string.no_chats else R.string.pick_chat)
        b.setItems(items.toTypedArray()) { _, i ->
            val s = if (i < found.size) found[i].let { blank(SourceKind.WHATSAPP, it.second, it.third, it.first, it.second) }
            else blank(SourceKind.WHATSAPP, pkg = if (i == found.size) "com.whatsapp.w4b" else "com.whatsapp")
            edit(s)
        }.show()
    }

    private fun importOld() {
        if (!Needs.smsGranted(this)) { toast(getString(R.string.problem_sms)); return }
        val now = Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d ->
            val from = Calendar.getInstance().apply { clear(); set(y, m, d) }.timeInMillis
            Capture.io.execute {
                val n = Capture.scanSms(this, from)
                Sender.flush(this)
                runOnUiThread { toast(getString(R.string.imported, n)); render() }
            }
        }, now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH)).show()
    }

    // ───────── السجل
    private fun log() {
        title(R.string.tab_log)
        val items = Outbox.get(this).recent()
        if (items.isEmpty()) text(getString(R.string.empty_log))
        items.forEach { i ->
            val c = card()
            text((if (i.sent) "✓ " else "… ") + i.label + " — " + time(i.occurred), 14f, if (i.sent) green else amber, true, c)
            val j = try { JSONObject(i.body) } catch (e: Exception) { JSONObject() }
            val t = j.optString("title")
            if (t.isNotEmpty()) text(t, 13f, into = c)
            text(j.optString("text"), 14f, into = c)
            if (i.error.isNotEmpty()) text(i.error, 12f, red, into = c)
        }
    }

    // ───────── الإعدادات
    private fun connectionFields(): () -> Boolean {
        val url = field(R.string.f_url, cfg.url, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val key = field(if (cfg.configured) R.string.f_key_saved else R.string.f_key, "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val code = field(R.string.f_code, cfg.deviceCode)
        return {
            val u = url.text.toString().trim()
            val k = key.text.toString().trim()
            if (Server.hookUrl(u, BuildConfig.DEBUG) == null) { toast(getString(R.string.bad_url)); false }
            else if (k.isEmpty() && !cfg.configured) { toast(getString(R.string.need_key)); false }
            else {
                cfg.url = u; cfg.deviceCode = code.text.toString().trim()
                if (k.isNotEmpty()) { cfg.token = k; cfg.blocked = "" }
                true
            }
        }
    }

    private fun settings() {
        title(R.string.tab_settings)
        val save = connectionFields()
        button(getString(R.string.save_and_test)) { if (save()) runTest() }

        val lock = Switch(this)
        lock.text = getString(R.string.lock_feature); lock.isChecked = cfg.lock; lock.setPadding(0, dp(16), 0, dp(16))
        lock.setOnCheckedChangeListener { v, on ->
            if (!v.isPressed) return@setOnCheckedChangeListener
            if (on) {
                if (getSystemService(KeyguardManager::class.java).isDeviceSecure) { cfg.lock = true; unlocked = true }
                else { v.isChecked = false; toast(getString(R.string.no_device_lock)) }
            } else { v.isChecked = true; askLock(3) }
        }
        body.addView(lock)

        button(getString(R.string.export)) {
            val j = JSONObject().put("url", cfg.url).put("sources", Config.sourcesJson(cfg.sources))
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, j.toString()), getString(R.string.export)))
        }
        button(getString(R.string.import_settings)) {
            val e = EditText(this)
            AlertDialog.Builder(this).setTitle(R.string.import_settings).setView(e)
                .setPositiveButton(R.string.save) { _, _ ->
                    try {
                        val j = JSONObject(e.text.toString())
                        val list = Config.parseSources((j.optJSONArray("sources") ?: JSONArray()).toString())
                            .map { it.copy(since = System.currentTimeMillis()) }
                        val u = j.optString("url")
                        if (u.isNotEmpty() && u != cfg.url) { cfg.url = u; cfg.token = "" }   // عنوان جديد يحتاج مفتاحه
                        cfg.sources = list
                        render()
                    } catch (x: Exception) { toast(getString(R.string.bad_import)) }
                }.setNegativeButton(R.string.cancel, null).show()
        }
        button(getString(R.string.run_wizard)) { cfg.wizardDone = false; step = 0; render() }
        text(getString(R.string.about, BuildConfig.VERSION_NAME), 13f, Color.GRAY)
    }

    // ───────── معالج أول تشغيل
    private fun wizard() {
        text(getString(R.string.step_of, step + 1, 4), 13f, Color.GRAY)
        when (step) {
            0 -> {
                title(R.string.step_connect)
                val save = connectionFields()
                button(getString(R.string.test_and_next)) { if (save()) runTest { step = 1; render() } }
                button(getString(R.string.next_without_test)) { if (save()) { step = 1; render() } }
            }
            1 -> {
                sources()
                button(getString(R.string.next)) { if (cfg.sources.isEmpty()) toast(getString(R.string.no_sources)) else { step = 2; render() } }
                // اختيار محادثة واتساب من إشعار ظاهر يحتاج إذن قراءة الإشعارات
                if (!Alerts.listenerEnabled(this)) button(getString(R.string.perm_listener)) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            }
            2 -> {
                title(R.string.step_permissions)
                permissions()
                button(getString(R.string.next)) { step = 3; render() }
            }
            else -> {
                title(R.string.step_battery)
                text(getString(R.string.battery_help))
                button(getString(R.string.app_page)) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
                button(getString(R.string.finish)) {
                    cfg.wizardDone = true; screen = 0; step = 0
                    Jobs.ensure(this); NotifListener.instance?.rescan()
                    Capture.io.execute { Capture.scanSms(this) }
                    render()
                }
            }
        }
        if (step > 0) button(getString(R.string.back)) { step--; render() }
    }
}
