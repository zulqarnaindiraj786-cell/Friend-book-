package app.simplecounter

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

/** Handles a one-tap increment from the home-screen widget without opening the app. */
class CounterWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_ADD) return
        val preferences = context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE)
        val saved = preferences.getString(COUNTERS_KEY, null) ?: return
        val activeId = preferences.getLong(ACTIVE_COUNTER_KEY, -1L)
        runCatching {
            val counters = JSONArray(saved)
            for (index in 0 until counters.length()) {
                val counter = counters.optJSONObject(index) ?: continue
                if (counter.optLong("id", -2L) != activeId) continue
                val oldValue = counter.optInt("value", 0)
                val step = counter.optInt("step", 1).coerceIn(1, 1_000_000)
                val newValue = (oldValue.toLong() + step.toLong())
                    .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
                if (newValue != oldValue) {
                    val undo = counter.optJSONArray("undoStack") ?: JSONArray()
                    undo.put(oldValue)
                    while (undo.length() > 20) undo.remove(0)
                    counter.put("undoStack", undo)
                    counter.put("redoStack", JSONArray())
                    counter.put("value", newValue)
                    val history = counter.optJSONArray("history") ?: JSONArray()
                    history.put(JSONObject().apply {
                        put("delta", newValue.toLong() - oldValue.toLong())
                        put("value", newValue)
                        put("time", System.currentTimeMillis())
                    })
                    while (history.length() > 100) history.remove(0)
                    counter.put("history", history)
                    preferences.edit().putString(COUNTERS_KEY, counters.toString()).apply()
                }
                break
            }
        }
        CounterWidgetProvider.refreshAll(context)
    }

    companion object {
        const val ACTION_ADD = "app.simplecounter.action.WIDGET_ADD"
        private const val COUNTERS_KEY = "saved_counters_v1"
        private const val ACTIVE_COUNTER_KEY = "active_counter_v1"
    }
}
