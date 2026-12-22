package app.simplecounter

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import org.json.JSONArray

/** Small, offline home-screen glance widget for the currently selected counter. */
class CounterWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        appWidgetIds.forEach { updateWidget(context, manager, it) }
    }

    companion object {
        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, CounterWidgetProvider::class.java)
            manager.getAppWidgetIds(component).forEach { updateWidget(context, manager, it) }
        }

        private fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val preferences = context.getSharedPreferences("MainActivity", Context.MODE_PRIVATE)
            val selectedId = preferences.getLong("active_counter_v1", -1L)
            val counters = runCatching {
                JSONArray(preferences.getString("saved_counters_v1", "[]"))
            }.getOrDefault(JSONArray())
            var selectedName = "Number Counter"
            var selectedValue = 0
            var selectedStep = 1
            for (index in 0 until counters.length()) {
                val counter = counters.optJSONObject(index) ?: continue
                if (counter.optLong("id", -2L) == selectedId) {
                    selectedName = counter.optString("name", "Counter").take(32)
                    selectedValue = counter.optInt("value", 0)
                    selectedStep = counter.optInt("step", 1).coerceIn(1, 1_000_000)
                    break
                }
            }
            if (selectedId == -1L && counters.length() > 0) {
                val first = counters.optJSONObject(0)
                if (first != null) {
                    selectedName = first.optString("name", "Counter").take(32)
                    selectedValue = first.optInt("value", 0)
                    selectedStep = first.optInt("step", 1).coerceIn(1, 1_000_000)
                }
            }

            val views = RemoteViews(context.packageName, R.layout.counter_widget).apply {
                setTextViewText(R.id.widget_name, selectedName)
                setTextViewText(R.id.widget_value, selectedValue.toString())
                setTextViewText(R.id.widget_add_button, "+$selectedStep")
                setContentDescription(R.id.widget_root, "$selectedName, count $selectedValue. Tap to open Number Counter.")
                val openApp = Intent(context, MainActivity::class.java)
                val pending = PendingIntent.getActivity(
                    context,
                    widgetId,
                    openApp,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                setOnClickPendingIntent(R.id.widget_root, pending)
                val addIntent = Intent(context, CounterWidgetActionReceiver::class.java)
                    .setAction(CounterWidgetActionReceiver.ACTION_ADD)
                val addPending = PendingIntent.getBroadcast(
                    context,
                    widgetId + 50_000,
                    addIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                setOnClickPendingIntent(R.id.widget_add_button, addPending)
            }
            manager.updateAppWidget(widgetId, views)
        }
    }
}
