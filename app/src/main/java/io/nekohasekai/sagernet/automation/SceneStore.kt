package io.nekohasekai.sagernet.automation

import io.nekohasekai.sagernet.database.DataStore
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

internal object SceneStore {
    private const val CONFIG = "automation.rules.v1"
    private const val HISTORY = "automation.history"
    private val store get() = DataStore.configurationStore

    fun read(): Plan {
        val raw = store.getString(CONFIG) ?: return Plan()
        return runCatching {
            val json = JSONObject(raw)
            val items = json.getJSONArray("rules")
            val rules = List(items.length()) { index ->
                val row = items.getJSONObject(index)
                Rule(row.getString("id"), row.getString("name"), row.getBoolean("enabled"),
                    Link.valueOf(row.getString("link")), row.optString("ssid"), row.optString("bssid"),
                    row.optInt("from", -1), row.optInt("until", -1),
                    if (row.has("charging")) row.getBoolean("charging") else null,
                    row.optBoolean("any"), Action.valueOf(row.getString("action")), row.optLong("node"))
            }
            Plan(Mode.valueOf(json.getString("mode")), json.optBoolean("boot"), rules)
        }.getOrDefault(Plan())
    }

    fun save(plan: Plan) {
        val items = JSONArray()
        plan.rules.forEach { r ->
            items.put(JSONObject().put("id", r.id).put("name", r.name).put("enabled", r.enabled)
                .put("link", r.link.name).put("ssid", r.ssid).put("bssid", r.bssid)
                .put("from", r.from).put("until", r.until).put("charging", r.charging)
                .put("any", r.any).put("action", r.action.name).put("node", r.node))
        }
        store.putString(CONFIG, JSONObject().put("mode", plan.mode.name).put("boot", plan.boot)
            .put("rules", items).toString())
    }

    fun history() = store.getString(HISTORY).orEmpty()

    fun log(message: String) {
        val now = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date())
        val lines = listOf("$now  $message") + history().lines().filter(String::isNotBlank)
        store.putString(HISTORY, lines.take(24).joinToString("\n"))
    }
}
