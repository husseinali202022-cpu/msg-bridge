package io.github.husseinali202022.msgbridge

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.KeyguardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.view.WindowInsets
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
    private val dark = Color.parseColor("#085041")
    private val pale = Color.parseColor("#E1F5EE")
    private val red = Color.parseColor("#A32D2D")
    private val redPale = Color.parseColor("#FCEBEB")
    private val amber = Color.parseColor("#854F0B")
    private val amberPale = Color.parseColor("#FAEEDA")
    private val ink = Color.parseColor("#1C1C1C")
    private val muted = Color.parseColor("#66706C")
    private val page = Color.parseColor("#F5F7F6")
    private val line = Color.parseColor("#E1E6E4")
    private lateinit var header: TextView
    private lateinit var scroll: ScrollView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        screen = savedInstanceState?.getInt("screen") ?: intent.getIntExtra("screen", 0)
        step = savedInstanceState?.getInt("step") ?: 0
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL; setBackgroundColor(page) }
        header = TextView(this).apply { setBackgroundColor(dark); setTextColor(pale); textSize = 19f; setTypeface(typeface, Typeface.BOLD) }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(6), dp(14), dp(24)) }
        scroll = ScrollView(this).apply { addView(body) }
        tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Color.WHITE) }
        root.addView(header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(tabs, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        insets(root)
        setContentView(root)
        Jobs.ensure(this)
    }

    /** أندرويد 15 يرسم تحت أشرطة النظام: نحسب هوامشها ولوحة المفاتيح بأنفسنا. */
    @Suppress("DEPRECATION")
    private fun insets(root: View) {
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
        root.setOnApplyWindowInsetsListener { _, i ->
            val top: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val x = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                top = x.top; bottom = x.bottom
            } else {
                top = i.systemWindowInsetTop; bottom = i.systemWindowInsetBottom
            }
            header.setPadding(dp(18), top + dp(14), dp(18), dp(14))
            tabs.setPadding(0, dp(4), 0, bottom + dp(4))
            i
        }
        header.setPadding(dp(18), dp(14), dp(18), dp(14))
        tabs.setPadding(0, dp(4), 0, dp(4))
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
        t.setTextColor(color ?: ink)
        if (bold) t.setTypeface(t.typeface, Typeface.BOLD)
        t.setPadding(0, dp(3), 0, dp(3))
        into.addView(t, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return t
    }

    private fun heading(res: Int) = text(getString(res), 16f, muted, true).apply { setPadding(dp(4), dp(14), dp(4), dp(4)) }

    private fun shape(fill: Int, stroke: Int? = null, radius: Int = 14) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun pressable(fill: Int, stroke: Int? = null, radius: Int = 14): Drawable =
        RippleDrawable(ColorStateList.valueOf(Color.parseColor("#33000000")), shape(fill, stroke, radius), shape(Color.WHITE, null, radius))

    private fun button(label: CharSequence, into: LinearLayout = body, primary: Boolean = false, action: () -> Unit): Button {
        val b = Button(this)
        b.text = label; b.isAllCaps = false; b.textSize = 15f
        b.stateListAnimator = null
        b.background = if (primary) pressable(dark, radius = 24) else pressable(Color.WHITE, line, 24)
        b.setTextColor(if (primary) Color.WHITE else dark)
        b.minHeight = dp(48)
        b.setOnClickListener { action() }
        into.addView(b, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        return b
    }

    private fun card(fill: Int = Color.WHITE, into: LinearLayout = body): LinearLayout {
        val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)) }
        c.background = shape(fill, if (fill == Color.WHITE) line else null)
        into.addView(c, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        return c
    }

    private fun icon(res: Int, tint: Int, size: Int = 24) = ImageView(this).apply {
        setImageResource(res); imageTintList = ColorStateList.valueOf(tint)
        layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    }

    /** سطر: أيقونة، ثم عنوان وتحته وصف، ثم ما يُضاف في آخره. */
    private fun row(res: Int, tint: Int, title: String, sub: String, fill: Int = Color.WHITE): LinearLayout {
        val c = card(fill).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        c.addView(icon(res, tint))
        val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(12), 0) }
        text(title, 16f, ink, true, v)
        if (sub.isNotBlank()) text(sub, 13f, muted, into = v)
        c.addView(v, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        return c
    }

    private fun field(hint: Int, value: String = "", type: Int = InputType.TYPE_CLASS_TEXT, into: LinearLayout = body): EditText {
        text(getString(hint), 13f, muted, into = into)
        val e = EditText(this)
        e.setText(value); e.inputType = type
        if (type and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_URI ||
            type and InputType.TYPE_MASK_VARIATION == InputType.TYPE_TEXT_VARIATION_PASSWORD) e.textDirection = View.TEXT_DIRECTION_LTR
        into.addView(e, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return e
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun time(t: Long) = if (t <= 0) "—" else SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(t))

    private fun ago(t: Long): String {
        if (t <= 0) return getString(R.string.never)
        val m = (System.currentTimeMillis() - t) / 60000
        return when {
            m < 1 -> getString(R.string.just_now)
            m < 60 -> getString(R.string.minutes_ago, m.toInt())
            else -> time(t)
        }
    }

    private fun render() {
        val y = scroll.scrollY
        body.removeAllViews(); tabs.removeAllViews()
        if (!cfg.wizardDone) {
            tabs.visibility = View.GONE
            header.text = getString(R.string.app_name)
            wizard(); return
        }
        tabs.visibility = View.VISIBLE
        val names = listOf(R.string.tab_status, R.string.tab_sources, R.string.tab_log, R.string.tab_settings)
        val icons = listOf(R.drawable.ic_home, R.drawable.ic_inbox, R.drawable.ic_list, R.drawable.ic_settings)
        header.text = getString(if (screen == 0) R.string.app_name else names[screen])
        names.forEachIndexed { n, res ->
            val color = if (n == screen) green else muted
            val t = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; minimumHeight = dp(56) }
            t.background = pressable(Color.WHITE)
            t.addView(icon(icons[n], color))
            val label = TextView(this).apply { text = getString(res); textSize = 12f; maxLines = 1; gravity = Gravity.CENTER; setTextColor(color) }
            if (n == screen) label.setTypeface(label.typeface, Typeface.BOLD)
            t.addView(label)
            t.isClickable = true; t.isFocusable = true; t.isSelected = n == screen
            t.setOnClickListener { open(n) }
            tabs.addView(t, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        when (screen) { 0 -> status(); 1 -> sources(); 2 -> log(); else -> settings() }
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun open(i: Int) {
        if (cfg.lock && i >= 2 && !unlocked) { wanted = i; askLock(2) } else { screen = i; scroll.scrollTo(0, 0); render() }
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
        val problems = Alerts.problems(this)
        val (fill, color, res, head) = when {
            !cfg.configured -> Look(amberPale, amber, R.drawable.ic_warning, R.string.state_setup)
            problems.isNotEmpty() -> Look(redPale, red, R.drawable.ic_warning, R.string.state_problem)
            cfg.sources.isEmpty() -> Look(amberPale, amber, R.drawable.ic_warning, R.string.state_no_sources)
            else -> Look(pale, dark, R.drawable.ic_check, R.string.all_good)
        }
        val c = card(fill).apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(14), dp(20), dp(14), dp(18)) }
        c.addView(icon(res, color, 44))
        text(getString(head), 21f, color, true, c).gravity = Gravity.CENTER
        text(getString(R.string.stat_last, ago(cfg.lastOk)), 13f, color, into = c).gravity = Gravity.CENTER

        problems.forEach { row(R.drawable.ic_warning, red, it, "", redPale) }

        val box = Outbox.get(this)
        val day = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val pending = box.pendingCount()
        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun tile(label: Int, value: Int, start: Int) {
            val v = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)); background = shape(Color.WHITE, line) }
            text(getString(label), 13f, muted, into = v)
            text(value.toString(), 28f, ink, true, v)
            tiles.addView(v, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = start })
        }
        tile(R.string.stat_today, box.sentSince(day), 0)
        tile(R.string.stat_pending, pending, dp(10))
        body.addView(tiles, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })

        if (cfg.lastError.isNotEmpty() && (pending > 0 || cfg.blocked.isNotEmpty())) text(cfg.lastError, 13f, amber)
        if (cfg.excluded > 0) text(getString(R.string.stat_excluded, cfg.excluded), 13f, muted)
        permissions(onlyMissing = true)

        button(getString(R.string.send_now), primary = true) {
            cfg.blocked = ""
            Capture.io.execute { Capture.scanSms(this) }
            NotifListener.instance?.rescan()
            Capture.io.execute { Sender.flush(this) { runOnUiThread { render() } } }
        }
        button(getString(R.string.test_connection)) { runTest() }
    }

    private data class Look(val fill: Int, val color: Int, val icon: Int, val title: Int)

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

    private fun permissions(onlyMissing: Boolean = false) {
        fun need(ok: Boolean, label: Int, action: () -> Unit) {
            if (ok) {
                if (!onlyMissing) row(R.drawable.ic_check, green, getString(label), "")
                return
            }
            val c = row(R.drawable.ic_warning, amber, getString(label), getString(R.string.not_granted), amberPale)
            val b = Button(this)
            b.text = getString(R.string.fix); b.isAllCaps = false; b.stateListAnimator = null
            b.background = pressable(Color.WHITE, line, 20); b.setTextColor(dark)
            b.setOnClickListener { action() }
            c.addView(b, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        }
        if (Needs.sms(cfg)) need(Needs.smsGranted(this), R.string.perm_sms) {
            requestPermissions(arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS), 1)
        }
        if (Needs.notifications(cfg)) need(Alerts.listenerEnabled(this), R.string.perm_listener) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        if (Build.VERSION.SDK_INT >= 33) need(checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED, R.string.perm_alerts) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        need(getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName), R.string.perm_battery) { battery() }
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
        val list = cfg.sources
        if (list.isEmpty()) text(getString(R.string.no_sources), 14f, amber)
        list.forEach { src ->
            val res = when (src.kind) { SourceKind.SMS -> R.drawable.ic_sms; SourceKind.APP -> R.drawable.ic_app; SourceKind.WHATSAPP -> R.drawable.ic_chat }
            var d = getString(when (src.kind) { SourceKind.SMS -> R.string.kind_sms; SourceKind.APP -> R.string.kind_app; SourceKind.WHATSAPP -> R.string.kind_wa })
            d += " — " + src.match
            if (src.sender.isNotBlank()) d += "\n" + getString(R.string.f_sender_wa_short) + ": " + src.sender
            if (src.contains.isNotBlank()) d += "\n" + getString(R.string.f_contains_short) + ": " + src.contains
            d += "\n" + getString(R.string.server_rule, if (src.kind == SourceKind.SMS) src.name.ifBlank { src.match } else src.sourceName())
            val c = row(res, green, src.label.ifBlank { src.match }, d)
            c.addView(icon(R.drawable.ic_chevron, muted, 20))
            c.background = pressable(Color.WHITE, line)
            c.isClickable = true; c.isFocusable = true
            c.setOnClickListener { edit(src) }
        }
        button(getString(R.string.add_source), primary = true) {
            val kinds = arrayOf(getString(R.string.kind_sms), getString(R.string.kind_app), getString(R.string.kind_wa))
            AlertDialog.Builder(this).setTitle(R.string.add_source).setItems(kinds) { _, n ->
                when (n) { 0 -> edit(blank(SourceKind.SMS)); 1 -> pickApp(); else -> pickChat() }
            }.show()
        }
        if (list.any { it.kind == SourceKind.SMS }) button(getString(R.string.import_old)) { importOld() }
    }

    private fun confirmDelete(src: Source) {
        AlertDialog.Builder(this).setMessage(getString(R.string.delete_source, src.label.ifBlank { src.match }))
            .setPositiveButton(R.string.delete) { _, _ -> cfg.sources = cfg.sources.filter { it.id != src.id }; render() }
            .setNegativeButton(R.string.cancel, null).show()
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
        val dialog = AlertDialog.Builder(this).setView(ScrollView(this).apply { addView(v) })
        if (cfg.sources.any { it.id == s.id }) dialog.setNeutralButton(R.string.delete) { _, _ -> confirmDelete(s) }
        dialog.setPositiveButton(R.string.save) { _, _ ->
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
        val items = Outbox.get(this).recent()
        if (items.isEmpty()) text(getString(R.string.empty_log), 15f, muted)
        items.forEach { item ->
            val m = try { JSONObject(item.body) } catch (e: Exception) { JSONObject() }
            val c = card()
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(icon(if (item.sent) R.drawable.ic_check else R.drawable.ic_clock, if (item.sent) green else amber, 20))
            top.addView(TextView(this).apply { text = item.label; textSize = 14f; setTextColor(ink); setTypeface(typeface, Typeface.BOLD); setPadding(dp(8), 0, dp(8), 0) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            top.addView(TextView(this).apply { text = time(item.occurred); textSize = 12f; setTextColor(muted) })
            c.addView(top, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            val t = m.optString("title")
            if (t.isNotEmpty()) text(t, 13f, muted, into = c)
            text(m.optString("text"), 14f, into = c)
            if (item.error.isNotEmpty()) text(item.error, 12f, red, into = c)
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
        heading(R.string.step_connect)
        val save = connectionFields()
        button(getString(R.string.save_and_test), primary = true) { if (save()) runTest() }
        heading(R.string.section_privacy)

        val lock = Switch(this)
        lock.text = getString(R.string.lock_feature); lock.isChecked = cfg.lock; lock.setPadding(dp(4), dp(10), dp(4), dp(10))
        lock.setTextColor(ink)
        lock.setOnCheckedChangeListener { v, on ->
            if (!v.isPressed) return@setOnCheckedChangeListener
            if (on) {
                if (getSystemService(KeyguardManager::class.java).isDeviceSecure) { cfg.lock = true; unlocked = true }
                else { v.isChecked = false; toast(getString(R.string.no_device_lock)) }
            } else { v.isChecked = true; askLock(3) }
        }
        body.addView(lock)

        heading(R.string.section_copy)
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
        text(getString(R.string.about, BuildConfig.VERSION_NAME), 13f, muted).setPadding(dp(4), dp(18), dp(4), 0)
    }

    // ───────── معالج أول تشغيل
    private fun wizard() {
        text(getString(R.string.step_of, step + 1, 4), 13f, muted).setPadding(dp(4), dp(10), dp(4), 0)
        when (step) {
            0 -> {
                heading(R.string.step_connect)
                val save = connectionFields()
                button(getString(R.string.test_and_next), primary = true) { if (save()) runTest { step = 1; render() } }
                button(getString(R.string.next_without_test)) { if (save()) { step = 1; render() } }
            }
            1 -> {
                sources()
                button(getString(R.string.next), primary = true) { if (cfg.sources.isEmpty()) toast(getString(R.string.no_sources)) else { step = 2; render() } }
                // اختيار محادثة واتساب من إشعار ظاهر يحتاج إذن قراءة الإشعارات
                if (!Alerts.listenerEnabled(this)) button(getString(R.string.perm_listener)) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
            }
            2 -> {
                heading(R.string.step_permissions)
                permissions()
                button(getString(R.string.next), primary = true) { step = 3; render() }
            }
            else -> {
                heading(R.string.step_battery)
                text(getString(R.string.battery_help))
                button(getString(R.string.app_page)) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
                button(getString(R.string.finish), primary = true) {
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
