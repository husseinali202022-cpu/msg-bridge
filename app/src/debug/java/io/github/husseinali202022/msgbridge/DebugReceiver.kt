package io.github.husseinali202022.msgbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import org.json.JSONObject

class DebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val cfg = Config(context)
        val j = JSONObject(String(Base64.decode(intent.getStringExtra("cfg"), Base64.DEFAULT)))
        cfg.url = j.getString("url")
        cfg.token = j.getString("token")
        cfg.wizardDone = j.optBoolean("wizard", true)
        cfg.sources = Config.parseSources(j.getJSONArray("sources").toString()).map { it.copy(since = System.currentTimeMillis()) }
        cfg.blocked = ""
        Jobs.ensure(context)
    }
}
