package app.simplecounter

import android.app.AlertDialog
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.SoundPool
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.text.InputType
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private companion object {
        const val PRIVACY_POLICY_URL = "https://telegra.ph/Privacy-Policy-for-Number-Counter-12-17"
        const val COUNTERS_KEY = "saved_counters_v1"
        const val ACTIVE_COUNTER_KEY = "active_counter_v1"
        const val HAPTICS_KEY = "haptics_enabled"
        const val SOUND_ENABLED_KEY = "sound_feedback_enabled"
        const val SOUND_STYLE_KEY = "sound_feedback_style"
        const val STEP_KEY = "count_step"
        const val DARK_MODE_KEY = "dark_mode"
        const val KEEP_SCREEN_ON_KEY = "keep_screen_on"
        const val MAX_COUNTERS = 20
        const val BACKUP_FORMAT = "number-counter-backup"
        const val BACKUP_VERSION = 1
        const val MAX_BACKUP_CHARS = 1_000_000
        val COUNTER_COLOR_NAMES = arrayOf("Blue", "Green", "Orange", "Rose", "Purple", "Teal")
        val COUNTER_COLORS = intArrayOf(
            Color.rgb(49, 87, 213), Color.rgb(20, 138, 103), Color.rgb(194, 97, 24),
            Color.rgb(195, 66, 99), Color.rgb(118, 81, 201), Color.rgb(8, 126, 139)
        )
    }

    private data class CounterPreset(val name: String, val goal: Int?, val step: Int, val description: String, val tasbeehRound: Int? = null)

    private data class ImportedBackup(
        val counters: MutableList<Counter>,
        val activeCounterId: Long,
        val hapticsEnabled: Boolean,
        val soundFeedbackEnabled: Boolean,
        val soundStyle: Int,
        val darkMode: Boolean,
        val keepScreenOn: Boolean
    )

    private data class CountEntry(val delta: Long, val value: Int, val time: Long)

    private inner class WeeklyActivityChart : View(this@MainActivity) {
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = dp(10).toFloat()
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = dp(1).toFloat() }
        private var totals = List(7) { 0L }
        private var barColor = accentColor()
        private var labelColor = secondaryTextColor()
        private val dayLabels = Array(7) { "" }

        fun setData(values: List<Long>, color: Int) {
            totals = values.takeLast(7).let { List(7) { index -> it.getOrElse(index) { 0L } } }
            barColor = color
            labelColor = secondaryTextColor()
            val calendar = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                add(Calendar.DAY_OF_YEAR, -6)
            }
            for (index in 0 until 7) {
                dayLabels[index] = calendar.getDisplayName(Calendar.DAY_OF_WEEK, Calendar.SHORT, Locale.getDefault()) ?: ""
                calendar.add(Calendar.DAY_OF_YEAR, 1)
            }
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val left = dp(16).toFloat()
            val right = width.toFloat() - dp(16).toFloat()
            val baseline = height * 0.68f
            val top = dp(12).toFloat()
            val labelY = height.toFloat() - dp(6).toFloat()
            linePaint.color = if (darkMode) Color.rgb(75, 86, 103) else Color.rgb(218, 224, 236)
            canvas.drawLine(left, baseline, right, baseline, linePaint)
            labelPaint.color = labelColor
            val maxValue = (totals.maxOfOrNull { kotlin.math.abs(it) } ?: 0L).coerceAtLeast(1L).toFloat()
            val slot = (right - left) / 7f
            val barWidth = slot * 0.48f
            for (index in totals.indices) {
                val x = left + slot * (index + 0.5f)
                val magnitude = kotlin.math.abs(totals[index]).toFloat() / maxValue
                val barHeight = magnitude * (baseline - top)
                barPaint.color = if (totals[index] < 0L) Color.rgb(224, 112, 119) else barColor
                if (barHeight > 0f) {
                    val rect = android.graphics.RectF(x - barWidth / 2f, if (totals[index] < 0L) baseline else baseline - barHeight,
                        x + barWidth / 2f, if (totals[index] < 0L) baseline + minOf(barHeight * 0.35f, dp(12).toFloat()) else baseline)
                    canvas.drawRoundRect(rect, dp(5).toFloat(), dp(5).toFloat(), barPaint)
                }
                canvas.drawText(dayLabels[index], x, labelY, labelPaint)
            }
        }
    }

    private data class Counter(
        val id: Long,
        var name: String,
        var value: Int,
        var goal: Int? = null,
        var step: Int = 1,
        val history: MutableList<CountEntry> = mutableListOf(),
        var colorIndex: Int = 0,
        var pinned: Boolean = false,
        val undoStack: MutableList<Int> = mutableListOf(),
        var dailyGoal: Int? = null,
        val redoStack: MutableList<Int> = mutableListOf(),
        var tasbeehRound: Int? = null
    )

    private val counters = mutableListOf<Counter>()
    private val sessionStartValues = mutableMapOf<Long, Int>()
    private var nextCounterId = 1L
    private var activeCounterId = 0L
    private var hapticsEnabled = true
    private var soundFeedbackEnabled = true
    private var soundStyle = 0
    private var soundPool: SoundPool? = null
    private var soundIds = IntArray(0)
    private val loadedSoundIds = mutableSetOf<Int>()
    private val exportBackupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let(::writeBackupFile) }
    private val exportHistoryLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> uri?.let(::writeHistoryCsv) }
    private val importBackupLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(::readBackupFile) }
    private var pendingImport: ImportedBackup? = null
    private var darkMode = true
    private var keepScreenOn = false
    private var stepSize = 1

    private lateinit var number: TextView
    private lateinit var activeCounterLabel: TextView
    private lateinit var stepLabel: TextView
    private val stepQuickButtons = mutableListOf<TextView>()
    private lateinit var goalLabel: TextView
    private lateinit var goalProgress: ProgressBar
    private lateinit var dailyGoalLabel: TextView
    private lateinit var dailyGoalProgress: ProgressBar
    private lateinit var undoButton: Button
    private lateinit var redoButton: Button
    private lateinit var addButton: Button
    private lateinit var activitySummary: TextView
    private lateinit var counterListContainer: LinearLayout
    private lateinit var weeklyChart: WeeklyActivityChart
    private var counterSearchQuery = ""
    private var lastRenderedCounterId: Long? = null
    private var lastRenderedCount: Int? = null
    private var didInitialResume = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadLocalSettingsAndCounters()
        initializeSoundEffects()
        updateKeepScreenOnFlag()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        applySystemBars()
        buildScreen()
        renderCounter()
    }

    override fun onResume() {
        super.onResume()
        if (!didInitialResume) {
            didInitialResume = true
            return
        }
        if (!::number.isInitialized) return
        val sessionStartSnapshot = sessionStartValues.toMap()
        loadLocalSettingsAndCounters()
        sessionStartValues.clear()
        counters.forEach { counter ->
            sessionStartValues[counter.id] = sessionStartSnapshot[counter.id] ?: counter.value
        }
        renderCounter()
    }

    private fun applySystemBars() {
        val barColor = pageColor()
        window.statusBarColor = barColor
        window.navigationBarColor = barColor
        window.decorView.setBackgroundColor(barColor)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = !darkMode
        insetsController.isAppearanceLightNavigationBars = !darkMode
    }

    private fun updateKeepScreenOnFlag() {
        if (keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun initializeSoundEffects() {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        soundPool = SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(attributes)
            .build()
            .also { pool ->
                pool.setOnLoadCompleteListener { _, sampleId, status ->
                    if (status == 0) loadedSoundIds.add(sampleId)
                }
            }
        soundIds = intArrayOf(
            soundPool!!.load(this, R.raw.counter_soft_click, 1),
            soundPool!!.load(this, R.raw.counter_classic_click, 1),
            soundPool!!.load(this, R.raw.counter_goal_chime, 1)
        )
    }

    private fun playSound(style: Int, volume: Float = 0.7f) {
        val pool = soundPool ?: return
        val soundId = soundIds.getOrNull(style) ?: return
        if (soundId in loadedSoundIds) pool.play(soundId, volume, volume, 1, 0, 1f)
    }

    private fun playTapSound() {
        if (soundFeedbackEnabled) playSound(soundStyle)
    }

    private fun releaseSoundEffects() {
        soundPool?.release()
        soundPool = null
        loadedSoundIds.clear()
    }

    override fun onDestroy() {
        releaseSoundEffects()
        super.onDestroy()
    }

    private fun pageColor() = if (darkMode) Color.rgb(8, 22, 24) else Color.rgb(242, 247, 247)
    private fun primaryTextColor() = if (darkMode) Color.rgb(229, 246, 245) else Color.rgb(28, 48, 51)
    private fun secondaryTextColor() = if (darkMode) Color.rgb(151, 180, 182) else Color.rgb(96, 119, 122)
    private fun accentColor() = if (darkMode) Color.rgb(91, 211, 207) else Color.rgb(0, 119, 119)
    private fun accentSurfaceColor() = if (darkMode) Color.rgb(18, 57, 59) else Color.rgb(220, 241, 240)
    private fun surfaceColor() = if (darkMode) Color.rgb(17, 39, 42) else Color.WHITE
    private fun dialogBuilder() = AlertDialog.Builder(
        this,
        if (darkMode) R.style.CounterAlertDialogDark else R.style.CounterAlertDialogLight
    )

    private fun loadLocalSettingsAndCounters() {
        val prefs = getPreferences(MODE_PRIVATE)
        hapticsEnabled = prefs.getBoolean(HAPTICS_KEY, true)
        soundFeedbackEnabled = prefs.getBoolean(SOUND_ENABLED_KEY, true)
        soundStyle = prefs.getInt(SOUND_STYLE_KEY, 0).coerceIn(0, 1)
        darkMode = prefs.getBoolean(DARK_MODE_KEY, true)
        keepScreenOn = prefs.getBoolean(KEEP_SCREEN_ON_KEY, false)
        stepSize = prefs.getInt(STEP_KEY, 1).coerceIn(1, 100)
        val saved = prefs.getString(COUNTERS_KEY, null)
        if (!saved.isNullOrBlank()) {
            runCatching {
                val array = JSONArray(saved)
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optLong("id", 0L)
                    val name = item.optString("name", "").take(32)
                    val goal = item.optInt("goal", 0).takeIf { it > 0 }
                    val tasbeehRound = item.optInt("tasbeehRound", 0).takeIf { it in 1..1_000_000 }
                    val history = mutableListOf<CountEntry>()
                    val savedHistory = item.optJSONArray("history")
                    if (savedHistory != null) {
                        for (eventIndex in 0 until savedHistory.length()) {
                            val event = savedHistory.optJSONObject(eventIndex) ?: continue
                            val time = event.optLong("time", 0L)
                            if (time > 0L) {
                                history.add(CountEntry(event.optLong("delta", 0L), event.optInt("value", 0), time))
                            }
                        }
                    }
                    val undoStack = mutableListOf<Int>()
                    val savedUndo = item.optJSONArray("undoStack")
                    if (savedUndo != null) {
                        val firstUndo = (savedUndo.length() - 20).coerceAtLeast(0)
                        for (undoIndex in firstUndo until savedUndo.length()) {
                            undoStack.add(savedUndo.optInt(undoIndex, 0))
                        }
                    }
                    val redoStack = mutableListOf<Int>()
                    val savedRedo = item.optJSONArray("redoStack")
                    if (savedRedo != null) {
                        val firstRedo = (savedRedo.length() - 20).coerceAtLeast(0)
                        for (redoIndex in firstRedo until savedRedo.length()) {
                            redoStack.add(savedRedo.optInt(redoIndex, 0))
                        }
                    }
                    if (id > 0 && name.isNotBlank()) {
                        counters.add(Counter(
                            id, name, item.optInt("value", 0), goal,
                            item.optInt("step", stepSize).coerceIn(1, 1_000_000), history,
                            item.optInt("colorIndex", index % COUNTER_COLORS.size).coerceIn(0, COUNTER_COLORS.lastIndex),
                            item.optBoolean("pinned", false), undoStack,
                            item.optInt("dailyGoal", 0).takeIf { it > 0 }, redoStack, tasbeehRound
                        ))
                    }
                }
            }
        }
        if (counters.isEmpty()) counters.add(Counter(1L, "Counter 1", 0))
        nextCounterId = (counters.maxOfOrNull { it.id } ?: 0L) + 1L
        val requestedId = prefs.getLong(ACTIVE_COUNTER_KEY, counters.first().id)
        activeCounterId = counters.firstOrNull { it.id == requestedId }?.id ?: counters.first().id
        stepSize = currentCounter().step
        sessionStartValues.clear()
        counters.forEach { sessionStartValues[it.id] = it.value }
        saveCounters()
    }

    private fun buildScreen() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(20), dp(24), dp(16))
            setBackgroundColor(pageColor())
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val brand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "Number Counter"
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(primaryTextColor())
            gravity = Gravity.CENTER_VERTICAL
        }
        val subtitle = TextView(this).apply {
            text = "A simple space for every count"
            textSize = 12f
            setTextColor(secondaryTextColor())
            gravity = Gravity.CENTER_VERTICAL
        }
        brand.addView(title)
        brand.addView(subtitle)
        header.addView(brand, LinearLayout.LayoutParams(0, dp(52), 1f))
        val settings = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = rippleBackground(surfaceColor(), dp(14))
            elevation = dp(2).toFloat()
            contentDescription = "Open app settings"
            isClickable = true
            isFocusable = true
            setOnClickListener { showSettings() }
            addView(TextView(this@MainActivity).apply {
                text = "⚙"
                textSize = 19f
                gravity = Gravity.CENTER
                setTextColor(primaryTextColor())
            }, LinearLayout.LayoutParams(-1, dp(27)))
            addView(TextView(this@MainActivity).apply {
                text = "Settings"
                textSize = 9f
                gravity = Gravity.CENTER
                setTextColor(secondaryTextColor())
            }, LinearLayout.LayoutParams(-1, dp(15)))
        }
        header.addView(settings, LinearLayout.LayoutParams(dp(62), dp(48)))
        page.addView(header, matchWrap())

        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(surfaceColor(), dp(18))
        }
        val counterPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val insightsPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val countersPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val tabPanels = android.widget.FrameLayout(this)
        tabPanels.addView(counterPanel, android.widget.FrameLayout.LayoutParams(-1, -2))
        tabPanels.addView(insightsPanel, android.widget.FrameLayout.LayoutParams(-1, -2))
        tabPanels.addView(countersPanel, android.widget.FrameLayout.LayoutParams(-1, -2))
        val tabButtons = mutableListOf<TextView>()
        var selectedTab = 0
        fun selectTab(index: Int) {
            selectedTab = index
            counterPanel.visibility = if (index == 0) View.VISIBLE else View.GONE
            insightsPanel.visibility = if (index == 1) View.VISIBLE else View.GONE
            countersPanel.visibility = if (index == 2) View.VISIBLE else View.GONE
            tabButtons.forEachIndexed { i, tab ->
                val selected = i == index
                tab.setTextColor(if (selected && darkMode) Color.rgb(6, 36, 38) else if (selected) Color.WHITE else secondaryTextColor())
                tab.background = rounded(if (selected) accentColor() else Color.TRANSPARENT, dp(14))
                tab.contentDescription = "${tab.text}${if (selected) ", selected" else ", tab"}"
            }
        }
        listOf("Counter", "Insights", "Counters").forEachIndexed { index, label ->
            val tab = TextView(this).apply {
                text = label
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setOnClickListener { selectTab(index) }
            }
            tabButtons.add(tab)
            tabBar.addView(tab, LinearLayout.LayoutParams(0, dp(42), 1f))
        }
        selectTab(0)
        page.addView(tabBar, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(12) })
        page.addView(tabPanels, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        activeCounterLabel = TextView(this).apply {
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(accentColor())
            gravity = Gravity.CENTER
            background = rounded(accentSurfaceColor(), dp(18))
            isClickable = true
            isFocusable = true
            contentDescription = "Choose counter"
            setOnClickListener { showCounterChooser() }
        }
        counterPanel.addView(activeCounterLabel, LinearLayout.LayoutParams(-1, dp(44)).apply {
            topMargin = dp(8)
        })

        val countCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(14), dp(20), dp(18))
            background = cardSurface(28)
            elevation = dp(3).toFloat()
        }
        val totalCaption = TextView(this).apply {
            text = "CURRENT TOTAL"
            textSize = 11f
            letterSpacing = 0.12f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(secondaryTextColor())
            gravity = Gravity.CENTER
        }
        countCard.addView(totalCaption, LinearLayout.LayoutParams(-1, dp(24)))
        number = TextView(this).apply {
            textSize = 84f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(primaryTextColor())
            gravity = Gravity.CENTER
            includeFontPadding = false
            contentDescription = "Counter value. Tap to copy; long press to enter a value."
            isClickable = true
            isLongClickable = true
            setOnClickListener {
                val clipboard = getSystemService(android.content.ClipboardManager::class.java)
                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("${currentCounter().name} count", currentCounter().value.toString()))
                Toast.makeText(this@MainActivity, "Count copied", Toast.LENGTH_SHORT).show()
            }
            setOnLongClickListener {
                showSetCurrentCount()
                true
            }
        }
        countCard.addView(number, LinearLayout.LayoutParams(-1, dp(116)).apply {
            topMargin = dp(4)
            bottomMargin = dp(6)
        })

        goalLabel = TextView(this).apply {
            textSize = 13f
            setTextColor(accentColor())
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        countCard.addView(goalLabel, LinearLayout.LayoutParams(-1, dp(24)).apply {
            topMargin = dp(2)
        })
        goalProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(accentColor())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(if (darkMode) Color.rgb(64, 73, 90) else Color.rgb(220, 226, 240))
            visibility = View.GONE
        }
        countCard.addView(goalProgress, LinearLayout.LayoutParams(-1, dp(6)).apply {
            bottomMargin = dp(4)
        })
        dailyGoalLabel = TextView(this).apply {
            textSize = 12f
            setTextColor(secondaryTextColor())
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        countCard.addView(dailyGoalLabel, LinearLayout.LayoutParams(-1, dp(22)).apply {
            topMargin = dp(6)
        })
        dailyGoalProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(accentColor())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(if (darkMode) Color.rgb(44, 78, 80) else Color.rgb(220, 232, 232))
            visibility = View.GONE
        }
        countCard.addView(dailyGoalProgress, LinearLayout.LayoutParams(-1, dp(5)).apply {
            bottomMargin = dp(4)
        })
        counterPanel.addView(countCard, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(16)
        })

        val activityCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = cardSurface(18)
            isClickable = true
            isFocusable = true
            contentDescription = "Open activity statistics"
            setOnClickListener { showHistoryAndStats() }
        }
        val activityTitle = TextView(this).apply {
            text = "RECENT ACTIVITY  ·  TAP FOR DETAILS"
            textSize = 10f
            letterSpacing = 0.08f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(secondaryTextColor())
        }
        activityCard.addView(activityTitle, LinearLayout.LayoutParams(-1, dp(20)))
        activitySummary = TextView(this).apply {
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(primaryTextColor())
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        activityCard.addView(activitySummary, LinearLayout.LayoutParams(-1, dp(58)))
        insightsPanel.addView(activityCard, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(8)
        })
        val chartCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(8))
            background = cardSurface(18)
        }
        chartCard.addView(TextView(this).apply {
            text = "7-DAY COUNT TREND"
            textSize = 11f
            letterSpacing = 0.08f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(secondaryTextColor())
        }, LinearLayout.LayoutParams(-1, dp(22)))
        weeklyChart = WeeklyActivityChart()
        chartCard.addView(weeklyChart, LinearLayout.LayoutParams(-1, dp(132)))
        insightsPanel.addView(chartCard, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(12)
        })
        fun addTabAction(panel: LinearLayout, title: String, subtitle: String, action: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(10))
                background = rounded(surfaceColor(), dp(16))
                isClickable = true
                isFocusable = true
                setOnClickListener { action() }
            }
            item.addView(TextView(this).apply {
                text = title
                textSize = 15f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(primaryTextColor())
            }, LinearLayout.LayoutParams(-1, -2))
            item.addView(TextView(this).apply {
                text = subtitle
                textSize = 12f
                setTextColor(secondaryTextColor())
            }, LinearLayout.LayoutParams(-1, -2))
            panel.addView(item, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        addTabAction(insightsPanel, "Full history & stats", "Review changes, streaks and totals") { showHistoryAndStats() }
        addTabAction(insightsPanel, "Export activity CSV", "Save count changes as a spreadsheet") { exportHistoryCsv() }
        addTabAction(insightsPanel, "Share summary", "Share your counters with another app") { shareCounterSummary() }

        countersPanel.addView(TextView(this).apply {
            text = "Your counters"
            textSize = 22f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(primaryTextColor())
            setPadding(dp(4), dp(14), dp(4), dp(4))
        }, matchWrap())
        countersPanel.addView(TextView(this).apply {
            text = "Create, organize, and switch between up to $MAX_COUNTERS counters."
            textSize = 13f
            setTextColor(secondaryTextColor())
        }, matchWrap())
        val counterSearch = EditText(this).apply {
            hint = "Search counters"
            textSize = 15f
            isSingleLine = true
            setPadding(dp(14), 0, dp(14), 0)
            setTextColor(primaryTextColor())
            setHintTextColor(secondaryTextColor())
            background = rounded(surfaceColor(), dp(16))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    counterSearchQuery = s?.toString().orEmpty()
                    renderCounterList()
                }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
        }
        countersPanel.addView(counterSearch, LinearLayout.LayoutParams(-1, dp(48)).apply {
            topMargin = dp(14)
        })
        counterListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        countersPanel.addView(counterListContainer, matchWrap())
        addTabAction(countersPanel, "Manage counters", "Rename, pin, recolor or remove a counter") { showManageCounters() }
        addTabAction(countersPanel, "Add a counter", "Start a separate count") { addCounter() }
        addTabAction(countersPanel, "Browse presets", "Start a tracker or Tasbeeh cycle from a preset") { showCounterPresets() }
        addTabAction(countersPanel, "Set daily target", "Track the count you want to reach today") { showSetDailyGoal() }
        addTabAction(countersPanel, "Backup & restore", "Keep a portable copy of your counter data") { showBackupOptions() }

        stepLabel = TextView(this).apply {
            textSize = 12f
            setTextColor(secondaryTextColor())
            gravity = Gravity.CENTER
        }
        counterPanel.addView(stepLabel, LinearLayout.LayoutParams(-1, dp(26)).apply { topMargin = dp(8) })
        val quickStepRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        listOf(1, 5, 10, 25).forEach { quickStep ->
            val chip = TextView(this).apply {
                tag = quickStep
                text = "+$quickStep"
                textSize = 13f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    stepSize = quickStep
                    currentCounter().step = quickStep
                    getPreferences(MODE_PRIVATE).edit().putInt(STEP_KEY, quickStep).apply()
                    saveCounters()
                    renderCounter()
                }
            }
            stepQuickButtons.add(chip)
            quickStepRow.addView(chip, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            })
        }
        counterPanel.addView(quickStepRow, LinearLayout.LayoutParams(-1, dp(42)).apply {
            bottomMargin = dp(4)
        })

        addButton = Button(this).apply {
            text = "＋  Add 1"
            textSize = 22f
            isAllCaps = false
            setTextColor(Color.WHITE)
            contentDescription = "Increase count"
            background = rippleBackground(accentColor(), dp(24))
            minHeight = dp(76)
            stateListAnimator = null
            setOnClickListener { changeCount(stepSize) }
        }
        counterPanel.addView(addButton, LinearLayout.LayoutParams(-1, dp(80)).apply {
            topMargin = dp(8)
        })

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val minus = makeControlButton("−", "Decrease count") { changeCount(-stepSize) }
        undoButton = makeControlButton("Undo", "Undo last change") { undoLastChange() }
        redoButton = makeControlButton("Redo", "Redo last undone change") { redoLastChange() }
        val reset = makeControlButton("Reset", "Reset current counter") { confirmReset() }
        controls.addView(minus, LinearLayout.LayoutParams(0, dp(58), 1f).apply { marginEnd = dp(3) })
        controls.addView(undoButton, LinearLayout.LayoutParams(0, dp(58), 1f).apply {
            marginStart = dp(3)
            marginEnd = dp(3)
        })
        controls.addView(redoButton, LinearLayout.LayoutParams(0, dp(58), 1f).apply {
            marginStart = dp(3)
            marginEnd = dp(3)
        })
        controls.addView(reset, LinearLayout.LayoutParams(0, dp(58), 1f).apply { marginStart = dp(3) })
        counterPanel.addView(controls, LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(14) })

        val customAdjust = TextView(this).apply {
            text = "＋  Custom adjustment"
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(accentColor())
            gravity = Gravity.CENTER
            background = rounded(accentSurfaceColor(), dp(16))
            isClickable = true
            isFocusable = true
            contentDescription = "Add or subtract a custom amount"
            setOnClickListener { showCustomAdjustment() }
        }
        counterPanel.addView(customAdjust, LinearLayout.LayoutParams(-1, dp(48)).apply {
            topMargin = dp(10)
        })

        val privacyPolicy = TextView(this).apply {
            text = "Privacy Policy"
            textSize = 14f
            setTextColor(accentColor())
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { openPrivacyPolicy() }
        }
        page.addView(privacyPolicy, LinearLayout.LayoutParams(-1, dp(40)).apply {
            topMargin = dp(8)
        })
        ViewCompat.setOnApplyWindowInsetsListener(page) { view, windowInsets ->
            val safeInsets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(
                dp(24) + safeInsets.left,
                dp(20) + safeInsets.top,
                dp(24) + safeInsets.right,
                dp(16) + safeInsets.bottom
            )
            windowInsets
        }
        val scrollContainer = android.widget.ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(pageColor())
            addView(page, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        setContentView(scrollContainer)
    }

    private fun makeControlButton(label: String, description: String, action: () -> Unit) =
        Button(this).apply {
            text = label
            textSize = if (label == "Undo" || label == "Redo") 13f else if (label == "−") 20f else 14f
            isAllCaps = false
            setTextColor(primaryTextColor())
            contentDescription = description
            background = rippleBackground(surfaceColor(), dp(18))
            stateListAnimator = null
            setOnClickListener { action() }
        }

    private fun showCounterChooser() {
        val shownCounters = counters.sortedByDescending { it.pinned }
        val labels = shownCounters.map { "${if (it.pinned) "★ " else ""}${it.name}   ·   ${it.value}" }.toTypedArray()
        dialogBuilder()
            .setTitle("Choose a counter")
            .setItems(labels) { _, selected ->
                activeCounterId = shownCounters[selected].id
                stepSize = currentCounter().step
                saveCounters()
                renderCounter()
            }
            .setNeutralButton("Add counter") { _, _ -> addCounter() }
            .setPositiveButton("Manage") { _, _ -> showManageCounters() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showManageCounters() {
        val pinAction = if (currentCounter().pinned) "Unpin current counter" else "Pin current counter"
        val actions = mutableListOf("Add another counter", "Create from preset", "Rename current counter", "Set current count", "Set a target", "Set a daily target", "Set Tasbeeh cycle", "History & stats", "Set counter color", pinAction, "Back up / restore", "Export history CSV", "Share counter summary")
        if (currentCounter().goal != null) actions.add("Clear target")
        if (currentCounter().dailyGoal != null) actions.add("Clear daily target")
        if (currentCounter().tasbeehRound != null) actions.add("Clear Tasbeeh cycle")
        if (counters.size > 1) actions.add("Delete current counter")
        dialogBuilder()
            .setTitle("Manage counters")
            .setItems(actions.toTypedArray()) { _, selected ->
                when (actions[selected]) {
                    "Add another counter" -> addCounter()
                    "Create from preset" -> showCounterPresets()
                    "Rename current counter" -> showRenameCounter()
                    "Set current count" -> showSetCurrentCount()
                    "Pin current counter", "Unpin current counter" -> toggleCurrentCounterPin()
                    "Set a target" -> showSetTarget()
                    "Set a daily target" -> showSetDailyTarget()
                    "Set Tasbeeh cycle" -> showTasbeehCyclePicker()
                    "History & stats" -> showHistoryAndStats()
                    "Set counter color" -> showCounterColorPicker()
                    "Back up / restore" -> showBackupOptions()
                    "Export history CSV" -> exportHistoryCsv()
                    "Share counter summary" -> shareCounterSummary()
                    "Clear target" -> clearTarget()
                    "Clear daily target" -> clearDailyTarget()
                    "Clear Tasbeeh cycle" -> clearTasbeehCycle()
                    "Delete current counter" -> confirmDeleteCounter()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showCounterColorPicker() {
        val counter = currentCounter()
        dialogBuilder()
            .setTitle("Color for ${counter.name}")
            .setSingleChoiceItems(COUNTER_COLOR_NAMES, counter.colorIndex) { dialog, selected ->
                counter.colorIndex = selected
                saveCounters()
                renderCounter()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun toggleCurrentCounterPin() {
        val counter = currentCounter()
        counter.pinned = !counter.pinned
        saveCounters()
        renderCounter()
        Toast.makeText(this, if (counter.pinned) "${counter.name} pinned to the top." else "${counter.name} unpinned.", Toast.LENGTH_SHORT).show()
    }

    private fun showSetCurrentCount() {
        val counter = currentCounter()
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            setTextColor(primaryTextColor())
            setHintTextColor(secondaryTextColor())
            backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor())
            hint = "Enter the new count"
            setText(counter.value.toString())
            setSelection(text.length)
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), 0)
            addView(input, matchWrap())
        }
        val dialog = dialogBuilder()
            .setTitle("Set ${counter.name} count")
            .setMessage("You can enter a positive or negative whole number. This change will be saved in history and can be undone.")
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Set count", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val newValue = input.text.toString().trim().toIntOrNull()
            if (newValue == null) {
                input.error = "Enter a whole number"
            } else {
                val oldValue = counter.value
                counter.value = newValue
                if (newValue != oldValue) {
                    pushUndoValue(counter, oldValue)
                    counter.redoStack.clear()
                }
                recordCountChange(counter, oldValue, newValue)
                saveCounters()
                renderCounter()
                dialog.dismiss()
            }
        }
    }

    private fun showCustomAdjustment() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            setTextColor(primaryTextColor())
            setHintTextColor(secondaryTextColor())
            backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor())
            hint = "For example: 25 or -10"
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), 0)
            addView(input, matchWrap())
        }
        val dialog = dialogBuilder()
            .setTitle("Custom adjustment")
            .setMessage("Enter a positive amount to add or a negative amount to subtract. This change is saved in history and can be undone.")
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Apply", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val amount = input.text.toString().trim().toIntOrNull()
            if (amount == null || amount == 0) {
                input.error = "Enter a non-zero whole number"
            } else {
                changeCount(amount)
                dialog.dismiss()
            }
        }
    }

    private fun showRenameCounter() {
        val counter = currentCounter()
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setTextColor(primaryTextColor())
            setHintTextColor(secondaryTextColor())
            backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor())
            hint = "Counter name (up to 32 characters)"
            setText(counter.name)
            setSelection(text.length)
            filters = arrayOf(android.text.InputFilter.LengthFilter(32))
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), 0)
            addView(input, matchWrap())
        }
        val dialog = dialogBuilder()
            .setTitle("Rename counter")
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val newName = input.text.toString().trim()
            val duplicate = counters.any { it.id != counter.id && it.name.equals(newName, ignoreCase = true) }
            if (newName.isBlank()) {
                input.error = "Enter a name"
            } else if (duplicate) {
                input.error = "A counter already uses this name"
            } else {
                counter.name = newName
                saveCounters()
                renderCounter()
                dialog.dismiss()
            }
        }
    }

    private fun showSetTarget() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(primaryTextColor())
            setHintTextColor(secondaryTextColor())
            backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor())
            hint = "Enter a target count"
            currentCounter().goal?.let { setText(it.toString()) }
            setSelection(text.length)
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), 0)
            addView(input, matchWrap())
        }
        dialogBuilder()
            .setTitle("Target for ${currentCounter().name}")
            .setMessage("Set a positive target. Progress is saved only on this device.")
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save target") { _, _ ->
                val target = input.text.toString().trim().toIntOrNull()
                if (target == null || target <= 0) {
                    Toast.makeText(this, "Enter a target greater than zero.", Toast.LENGTH_SHORT).show()
                } else {
                    currentCounter().goal = target
                    saveCounters()
                    renderCounter()
                }
            }
            .show()
    }

    private fun showSetDailyGoal() {
        val counter = currentCounter()
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(primaryTextColor())
            setHintTextColor(secondaryTextColor())
            backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor())
            hint = "For example: 8"
            counter.dailyGoal?.let { setText(it.toString()) }
            setSelection(text.length)
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), 0)
            addView(input, matchWrap())
        }
        val dialog = dialogBuilder()
            .setTitle("Daily target for ${counter.name}")
            .setMessage("Track the net count change from midnight. Progress resets automatically each new day; your history stays saved.")
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save daily target", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val target = input.text.toString().trim().toIntOrNull()
            if (target == null || target <= 0) {
                input.error = "Enter a target greater than zero"
            } else {
                counter.dailyGoal = target
                saveCounters()
                renderCounter()
                dialog.dismiss()
            }
        }
    }

    private fun clearDailyTarget() {
        currentCounter().dailyGoal = null
        saveCounters()
        renderCounter()
    }

    private fun clearTarget() {
        currentCounter().goal = null
        saveCounters()
        renderCounter()
    }

    private fun showTasbeehCyclePicker() {
        val sizes = intArrayOf(33, 34, 99, 100)
        val labels = sizes.map { "$it-count cycle" }.toMutableList().apply { add("Custom cycle…") }.toTypedArray()
        dialogBuilder()
            .setTitle("Tasbeeh cycle size")
            .setSingleChoiceItems(labels, currentCounter().tasbeehRound?.let { sizes.indexOf(it) } ?: -1) { dialog, selected ->
                dialog.dismiss()
                if (selected == sizes.size) showCustomTasbeehCyclePicker()
                else setTasbeehCycle(sizes[selected])
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCustomTasbeehCyclePicker() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "Enter counts per cycle"
            setTextColor(primaryTextColor())
            setHintTextColor(secondaryTextColor())
            backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor())
            currentCounter().tasbeehRound?.let { setText(it.toString()) }
            setSelection(text.length)
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), 0)
            addView(input, matchWrap())
        }
        val dialog = dialogBuilder()
            .setTitle("Custom Tasbeeh cycle")
            .setMessage("Choose how many counts complete one round.")
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val size = input.text.toString().trim().toIntOrNull()
            if (size == null || size !in 1..1_000_000) {
                input.error = "Enter a value from 1 to 1,000,000"
            } else {
                setTasbeehCycle(size)
                dialog.dismiss()
            }
        }
    }

    private fun setTasbeehCycle(size: Int) {
        val counter = currentCounter()
        counter.tasbeehRound = size
        counter.goal = null
        saveCounters()
        renderCounter()
    }

    private fun clearTasbeehCycle() {
        currentCounter().tasbeehRound = null
        saveCounters()
        renderCounter()
    }

    private fun showCounterPresets() {
        val presets = listOf(
            CounterPreset("سُبْحَانَ اللّٰہ", null, 1, "SubhanAllah · 33-count cycle", 33),
            CounterPreset("الْحَمْدُ لِلّٰہ", null, 1, "Alhamdulillah · 33-count cycle", 33),
            CounterPreset("اللّٰہُ أَکْبَر", null, 1, "Allahu Akbar · 34-count cycle", 34),
            CounterPreset("اَسْتَغْفِرُاللّٰہ", null, 1, "Astaghfirullah · 100-count cycle", 100),
            CounterPreset("دُرُودِ شَرِیف", null, 1, "Salawat · 100-count cycle", 100),
            CounterPreset("Water glasses", 8, 1, "Daily hydration tally"),
            CounterPreset("Daily steps", 10_000, 500, "Track steps in 500-step batches"),
            CounterPreset("Workout reps", 100, 10, "Count repetitions in sets of ten"),
            CounterPreset("Books read", 12, 1, "Yearly reading goal"),
            CounterPreset("Tasks completed", 5, 1, "Daily task tally")
        )
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(6), dp(18), dp(8))
        }
        val scroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(list, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        val dialog = dialogBuilder()
            .setTitle("Start with a preset")
            .setView(scroll)
            .setNegativeButton("Close", null)
            .create()

        fun createPreset(preset: CounterPreset) {
            if (counters.size >= MAX_COUNTERS) {
                Toast.makeText(this, "You can create up to $MAX_COUNTERS counters.", Toast.LENGTH_SHORT).show()
                return
            }
            val id = nextCounterId++
            val colorIndex = counters.size % COUNTER_COLORS.size
            counters.add(Counter(
                id, preset.name, 0, preset.goal, preset.step,
                colorIndex = colorIndex, tasbeehRound = preset.tasbeehRound
            ))
            activeCounterId = id
            stepSize = preset.step
            getPreferences(MODE_PRIVATE).edit().putInt(STEP_KEY, stepSize).apply()
            saveCounters()
            renderCounter()
        }

        presets.forEach { preset ->
            val urduName = containsUrduScript(preset.name)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(12))
                background = rippleBackground(surfaceColor(), dp(16))
                isClickable = true
                isFocusable = true
                contentDescription = "${preset.name}. ${preset.description}. Tap to add counter."
                setOnClickListener {
                    dialog.dismiss()
                    createPreset(preset)
                }
            }
            row.addView(TextView(this).apply {
                text = preset.name
                textSize = if (urduName) 22f else 16f
                typeface = Typeface.create(if (urduName) "serif" else "sans-serif-medium", Typeface.BOLD)
                gravity = if (urduName) Gravity.END or Gravity.CENTER_VERTICAL else Gravity.CENTER_VERTICAL
                textDirection = if (urduName) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
                setTextColor(if (urduName) accentColor() else primaryTextColor())
                includeFontPadding = false
            }, LinearLayout.LayoutParams(-1, dp(if (urduName) 38 else 28)))
            row.addView(TextView(this).apply {
                text = preset.description
                textSize = 12f
                setTextColor(secondaryTextColor())
                gravity = if (urduName) Gravity.END else Gravity.START
            }, LinearLayout.LayoutParams(-1, dp(22)))
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        dialog.show()
    }

    private fun addCounter() {
        if (counters.size >= MAX_COUNTERS) {
            Toast.makeText(this, "You can create up to $MAX_COUNTERS counters.", Toast.LENGTH_SHORT).show()
            return
        }
        val id = nextCounterId++
        counters.add(Counter(id, "Counter $id", 0, step = stepSize, colorIndex = counters.size % COUNTER_COLORS.size))
        sessionStartValues[id] = 0
        activeCounterId = id
        saveCounters()
        renderCounter()
    }

    private fun confirmDeleteCounter() {
        if (counters.size <= 1) return
        dialogBuilder()
            .setTitle("Delete ${currentCounter().name}?")
            .setMessage("This removes this counter and its saved value from this device.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                val deletedId = activeCounterId
                counters.removeAll { it.id == deletedId }
                sessionStartValues.remove(deletedId)
                activeCounterId = counters.first().id
                stepSize = currentCounter().step
                saveCounters()
                renderCounter()
            }
            .show()
    }

    private fun showSettings() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(4))
        }
        fun addSettingsSection(title: String) {
            content.addView(TextView(this).apply {
                text = title.uppercase(Locale.getDefault())
                textSize = 10f
                letterSpacing = 0.12f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(accentColor())
                setPadding(0, dp(14), 0, dp(5))
            }, matchWrap())
        }
        addSettingsSection("Feedback")
        val haptics = CheckBox(this).apply {
            text = "Haptic feedback on button taps"
            textSize = 14f
            minHeight = dp(48)
            setPadding(dp(4), dp(4), 0, dp(4))
            isChecked = hapticsEnabled
            setOnCheckedChangeListener { _, enabled ->
                hapticsEnabled = enabled
                getPreferences(MODE_PRIVATE).edit().putBoolean(HAPTICS_KEY, enabled).apply()
            }
        }
        haptics.setTextColor(primaryTextColor())
        haptics.buttonTintList = android.content.res.ColorStateList.valueOf(accentColor())
        content.addView(haptics, matchWrap())

        val keepScreenAwake = CheckBox(this).apply {
            text = "Keep screen awake while counting"
            textSize = 14f
            minHeight = dp(48)
            setPadding(dp(4), dp(4), 0, dp(4))
            isChecked = keepScreenOn
            setOnCheckedChangeListener { _, enabled ->
                keepScreenOn = enabled
                getPreferences(MODE_PRIVATE).edit().putBoolean(KEEP_SCREEN_ON_KEY, enabled).apply()
                updateKeepScreenOnFlag()
            }
        }
        keepScreenAwake.setTextColor(primaryTextColor())
        keepScreenAwake.buttonTintList = android.content.res.ColorStateList.valueOf(accentColor())
        content.addView(keepScreenAwake, matchWrap())

        val soundFeedback = CheckBox(this).apply {
            text = "Sound feedback on count taps"
            textSize = 14f
            minHeight = dp(48)
            setPadding(dp(4), dp(4), 0, dp(4))
            isChecked = soundFeedbackEnabled
            setOnCheckedChangeListener { _, enabled ->
                soundFeedbackEnabled = enabled
                getPreferences(MODE_PRIVATE).edit().putBoolean(SOUND_ENABLED_KEY, enabled).apply()
            }
        }
        soundFeedback.setTextColor(primaryTextColor())
        soundFeedback.buttonTintList = android.content.res.ColorStateList.valueOf(accentColor())
        content.addView(soundFeedback, matchWrap())

        val soundPicker = TextView(this).apply {
            text = "Tap sound: ${soundStyleLabel(soundStyle)}   ·   Change"
            textSize = 15f
            setTextColor(accentColor())
            setPadding(0, dp(6), 0, dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { showSoundPicker(this) }
        }
        content.addView(soundPicker, matchWrap())

        addSettingsSection("Appearance")
        var requestedDarkMode = darkMode
        val darkTheme = CheckBox(this).apply {
            text = "Dark mode"
            textSize = 14f
            minHeight = dp(48)
            setPadding(dp(4), dp(4), 0, dp(4))
            isChecked = darkMode
            setTextColor(primaryTextColor())
            buttonTintList = android.content.res.ColorStateList.valueOf(accentColor())
            setOnCheckedChangeListener { _, enabled -> requestedDarkMode = enabled }
        }
        content.addView(darkTheme, matchWrap())

        addSettingsSection("Counting")
        val step = TextView(this).apply {
            text = "Count step: $stepSize   ·   Change"
            textSize = 15f
            setTextColor(accentColor())
            setPadding(0, dp(14), 0, dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener { showStepPicker(this) }
        }
        content.addView(step, matchWrap())

        addSettingsSection("Your data")
        val manage = TextView(this).apply {
            text = "Manage counters"
            textSize = 15f
            setTextColor(accentColor())
            setPadding(0, dp(8), 0, dp(12))
            isClickable = true
            isFocusable = true
            setOnClickListener { showManageCounters() }
        }
        content.addView(manage, matchWrap())

        addSettingsSection("About & privacy")
        val about = TextView(this).apply {
            text = "Number Counter  •  Version 2.11\nWorks offline. Counters, targets, and settings stay on this device."
            textSize = 14f
            setTextColor(secondaryTextColor())
            setPadding(0, dp(8), 0, dp(12))
        }
        content.addView(about, matchWrap())

        val privacy = TextView(this).apply {
            text = "View Privacy Policy"
            textSize = 15f
            setTextColor(accentColor())
            setPadding(0, dp(8), 0, dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { openPrivacyPolicy() }
        }
        content.addView(privacy, matchWrap())

        val settingsScroll = android.widget.ScrollView(this).apply {
            isFillViewport = true
            addView(content, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        val settingsDialog = dialogBuilder()
            .setTitle("Settings")
            .setView(settingsScroll)
            .setPositiveButton("Done", null)
            .setNegativeButton("Cancel", null)
            .show()
        settingsDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            settingsDialog.dismiss()
            if (requestedDarkMode != darkMode) {
                darkMode = requestedDarkMode
                getPreferences(MODE_PRIVATE).edit().putBoolean(DARK_MODE_KEY, darkMode).apply()
                window.decorView.post { recreate() }
            }
        }
    }

    private fun containsUrduScript(value: String): Boolean = value.any { char ->
        char.code in 0x0600..0x06FF || char.code in 0x0750..0x077F || char.code in 0x08A0..0x08FF
    }

    private fun soundStyleLabel(style: Int) = when (style) {
        1 -> "Classic click"
        else -> "Soft click"
    }

    private fun showSoundPicker(soundLabelInSettings: TextView) {
        val options = arrayOf("Soft click", "Classic click")
        dialogBuilder()
            .setTitle("Choose tap sound")
            .setSingleChoiceItems(options, soundStyle) { dialog, which ->
                soundStyle = which
                getPreferences(MODE_PRIVATE).edit().putInt(SOUND_STYLE_KEY, which).apply()
                soundLabelInSettings.text = "Tap sound: ${soundStyleLabel(which)}   ·   Change"
                playSound(which)
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showStepPicker(stepLabelInSettings: TextView) {
        val options = intArrayOf(1, 2, 5, 10, 25, 50, 100)
        val labels = options.map { it.toString() }.toMutableList().apply { add("Custom…") }.toTypedArray()
        dialogBuilder()
            .setTitle("Change by")
            .setSingleChoiceItems(labels, options.indexOf(stepSize)) { dialog, which ->
                dialog.dismiss()
                if (which == options.size) {
                    showCustomStepPicker(stepLabelInSettings)
                } else {
                    updateCounterStep(options[which], stepLabelInSettings)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCustomStepPicker(stepLabelInSettings: TextView) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(primaryTextColor())
            setHintTextColor(secondaryTextColor())
            backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor())
            hint = "Enter a step from 1 to 1,000,000"
            setText(stepSize.toString())
            setSelection(text.length)
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), 0)
            addView(input, matchWrap())
        }
        val dialog = dialogBuilder()
            .setTitle("Custom tap step")
            .setView(panel)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value = input.text.toString().trim().toIntOrNull()
            if (value == null || value !in 1..1_000_000) {
                input.error = "Enter a number from 1 to 1,000,000"
            } else {
                updateCounterStep(value, stepLabelInSettings)
                dialog.dismiss()
            }
        }
    }

    private fun updateCounterStep(value: Int, stepLabelInSettings: TextView) {
        stepSize = value
        currentCounter().step = value
        getPreferences(MODE_PRIVATE).edit().putInt(STEP_KEY, value).apply()
        saveCounters()
        stepLabelInSettings.text = "Count step: $stepSize   ·   Change"
        renderCounter()
    }

    private fun pushUndoValue(counter: Counter, value: Int) {
        counter.undoStack.add(value)
        while (counter.undoStack.size > 20) counter.undoStack.removeAt(0)
    }

    private fun todayNetTotal(counter: Counter): Long {
        val startOfToday = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        return counter.history.filter { it.time >= startOfToday }.sumOf { it.delta }
    }

    private fun changeCount(delta: Int) {
        val counter = currentCounter()
        val oldTodayTotal = todayNetTotal(counter)
        val oldValue = counter.value
        counter.value = (counter.value.toLong() + delta.toLong())
            .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        if (counter.value != oldValue) {
            pushUndoValue(counter, oldValue)
            counter.redoStack.clear()
        }
        recordCountChange(counter, oldValue, counter.value)
        if (hapticsEnabled) window.decorView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        playTapSound()
        if (counter.goal != null && oldValue < counter.goal!! && counter.value >= counter.goal!!) {
            Toast.makeText(this, "${counter.name} target reached!", Toast.LENGTH_SHORT).show()
            if (soundFeedbackEnabled) playSound(2, 0.85f)
        }
        val dailyTarget = counter.dailyGoal
        if (dailyTarget != null && oldTodayTotal < dailyTarget && todayNetTotal(counter) >= dailyTarget) {
            Toast.makeText(this, "${counter.name} daily target reached!", Toast.LENGTH_SHORT).show()
            if (soundFeedbackEnabled) playSound(2, 0.85f)
        }
        val roundSize = counter.tasbeehRound
        if (roundSize != null && counter.value > oldValue) {
            val roundsCompleted = counter.value.coerceAtLeast(0) / roundSize - oldValue.coerceAtLeast(0) / roundSize
            if (roundsCompleted > 0) {
                Toast.makeText(this, if (roundsCompleted == 1) "Tasbeeh round complete" else "$roundsCompleted Tasbeeh rounds complete", Toast.LENGTH_SHORT).show()
                if (soundFeedbackEnabled) playSound(2, 0.85f)
            }
        }
        saveCounters()
        renderCounter()
    }

    private fun undoLastChange() {
        val counter = currentCounter()
        if (counter.undoStack.isEmpty()) return
        val oldValue = counter.value
        counter.redoStack.add(oldValue)
        while (counter.redoStack.size > 20) counter.redoStack.removeAt(0)
        counter.value = counter.undoStack.removeAt(counter.undoStack.lastIndex)
        recordCountChange(counter, oldValue, counter.value)
        if (hapticsEnabled) window.decorView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        playTapSound()
        saveCounters()
        renderCounter()
    }

    private fun redoLastChange() {
        val counter = currentCounter()
        if (counter.redoStack.isEmpty()) return
        val oldValue = counter.value
        pushUndoValue(counter, oldValue)
        counter.value = counter.redoStack.removeAt(counter.redoStack.lastIndex)
        recordCountChange(counter, oldValue, counter.value)
        if (hapticsEnabled) window.decorView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        playTapSound()
        saveCounters()
        renderCounter()
    }

    private fun confirmReset() {
        if (currentCounter().value == 0) return
        dialogBuilder()
            .setTitle("Reset ${currentCounter().name}?")
            .setMessage("Only this counter will be reset. Other counters will stay unchanged.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Reset") { _, _ ->
                val counter = currentCounter()
                val oldValue = counter.value
                pushUndoValue(counter, oldValue)
                counter.redoStack.clear()
                counter.value = 0
                recordCountChange(counter, oldValue, counter.value)
                saveCounters()
                renderCounter()
            }
            .show()
    }

    private fun currentCounter() = counters.first { it.id == activeCounterId }

    private fun countersAsJson() = JSONArray().apply {
        counters.forEach { counter ->
            put(JSONObject().apply {
                put("id", counter.id)
                put("name", counter.name)
                put("value", counter.value)
                put("step", counter.step)
                put("colorIndex", counter.colorIndex)
                put("pinned", counter.pinned)
                put("undoStack", JSONArray().apply { counter.undoStack.forEach { put(it) } })
                put("redoStack", JSONArray().apply { counter.redoStack.forEach { put(it) } })
                counter.goal?.let { put("goal", it) }
                counter.dailyGoal?.let { put("dailyGoal", it) }
                counter.tasbeehRound?.let { put("tasbeehRound", it) }
                put("history", JSONArray().apply {
                    counter.history.forEach { entry ->
                        put(JSONObject().apply {
                            put("delta", entry.delta)
                            put("value", entry.value)
                            put("time", entry.time)
                        })
                    }
                })
            })
        }
    }

    private fun saveCounters() {
        getPreferences(MODE_PRIVATE).edit()
            .putString(COUNTERS_KEY, countersAsJson().toString())
            .putLong(ACTIVE_COUNTER_KEY, activeCounterId)
            .apply()
    }

    private fun counterAccentColor(counter: Counter): Int {
        val base = COUNTER_COLORS[counter.colorIndex.coerceIn(0, COUNTER_COLORS.lastIndex)]
        return if (darkMode) blendColors(base, Color.WHITE, 0.35f) else base
    }

    private fun blendColors(foreground: Int, background: Int, foregroundWeight: Float): Int {
        val backgroundWeight = 1f - foregroundWeight
        return Color.rgb(
            (Color.red(foreground) * foregroundWeight + Color.red(background) * backgroundWeight).toInt(),
            (Color.green(foreground) * foregroundWeight + Color.green(background) * backgroundWeight).toInt(),
            (Color.blue(foreground) * foregroundWeight + Color.blue(background) * backgroundWeight).toInt()
        )
    }

    private fun renderCounter() {
        val counter = currentCounter()
        val counterAccent = counterAccentColor(counter)
        activeCounterLabel.setTextColor(counterAccent)
        activeCounterLabel.background = rounded(blendColors(counterAccent, pageColor(), 0.14f), dp(18))
        goalLabel.setTextColor(counterAccent)
        goalProgress.progressTintList = android.content.res.ColorStateList.valueOf(counterAccent)
        val urduCounterName = containsUrduScript(counter.name)
        activeCounterLabel.typeface = Typeface.create(
            if (urduCounterName) "serif" else "sans-serif-medium",
            if (urduCounterName) Typeface.BOLD else Typeface.NORMAL
        )
        activeCounterLabel.textSize = if (urduCounterName) 19f else 15f
        activeCounterLabel.textDirection = if (urduCounterName) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
        activeCounterLabel.text = if (urduCounterName) "${counter.name}  ${if (counter.pinned) "★" else ""}  ▾"
            else "${if (counter.pinned) "★ " else ""}${counter.name}   ▾"
        activeCounterLabel.contentDescription = "${counter.name}${if (counter.pinned) ", pinned" else ""}, tap to choose a counter"
        number.text = counter.value.toString()
        number.contentDescription = "${counter.name}, count ${counter.value}. Tap to copy; long press to edit."
        if (lastRenderedCounterId == counter.id && lastRenderedCount != null && lastRenderedCount != counter.value) {
            number.animate().cancel()
            number.scaleX = 0.94f
            number.scaleY = 0.94f
            number.alpha = 0.72f
            number.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(180L).start()
        }
        lastRenderedCounterId = counter.id
        lastRenderedCount = counter.value
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            number, dp(40), dp(84), dp(2), android.util.TypedValue.COMPLEX_UNIT_PX
        )
        addButton.text = "＋  Add $stepSize"
        addButton.contentDescription = "Increase ${counter.name} by $stepSize"
        addButton.background = rippleBackground(counterAccent, dp(22))
        addButton.setTextColor(if (darkMode) Color.rgb(6, 36, 38) else Color.WHITE)
        stepLabel.text = "Tap step  ·  Long-press total to edit"
        stepQuickButtons.forEach { chip ->
            val selected = chip.tag == stepSize
            chip.background = if (selected) rounded(accentColor(), dp(13)) else rippleBackground(surfaceColor(), dp(13))
            chip.setTextColor(if (selected && darkMode) Color.rgb(6, 36, 38) else if (selected) Color.WHITE else primaryTextColor())
            chip.contentDescription = "Set count increment to ${chip.tag}${if (selected) ", selected" else ""}"
        }
        val midnight = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val weekStart = Calendar.getInstance().apply {
            timeInMillis = midnight
            add(Calendar.DAY_OF_YEAR, -6)
        }.timeInMillis
        val todayTotal = counter.history.filter { it.time >= midnight }.sumOf { it.delta }
        val weekTotal = counter.history.filter { it.time >= weekStart }.sumOf { it.delta }
        val trendCalendar = Calendar.getInstance().apply {
            timeInMillis = weekStart
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val dailyTrend = (0 until 7).map {
            val dayStart = trendCalendar.timeInMillis
            trendCalendar.add(Calendar.DAY_OF_YEAR, 1)
            val nextDayStart = trendCalendar.timeInMillis
            counter.history.filter { entry -> entry.time >= dayStart && entry.time < nextDayStart }.sumOf { entry -> entry.delta }
        }
        weeklyChart.setData(dailyTrend, counterAccent)
        fun signed(total: Long) = if (total > 0) "+$total" else total.toString()
        val streak = activityStreakDays(counter)
        val sessionDelta = counter.value.toLong() - (sessionStartValues[counter.id] ?: counter.value).toLong()
        activitySummary.text = "Today  ${signed(todayTotal)}   ·   7 days  ${signed(weekTotal)}\n🔥  $streak-day streak   ·   This session  ${signed(sessionDelta)}"
        activitySummary.contentDescription = "Today ${signed(todayTotal)}; last seven days ${signed(weekTotal)}; $streak-day activity streak; this session ${signed(sessionDelta)}. Tap for details."
        val tasbeehRound = counter.tasbeehRound
        val goal = counter.goal
        if (tasbeehRound != null) {
            val total = counter.value.coerceAtLeast(0)
            val inRound = total % tasbeehRound
            val roundNumber = total / tasbeehRound + 1
            val progress = ((inRound.toDouble() / tasbeehRound.toDouble()) * 100).toInt().coerceIn(0, 100)
            goalLabel.text = "Round $roundNumber  ·  $inRound / $tasbeehRound"
            goalLabel.visibility = View.VISIBLE
            goalProgress.setProgress(progress, true)
            goalProgress.visibility = View.VISIBLE
        } else if (goal == null) {
            goalLabel.visibility = View.GONE
            goalProgress.visibility = View.GONE
        } else {
            val progress = ((counter.value.coerceAtLeast(0).toDouble() / goal.toDouble()) * 100)
                .toInt().coerceIn(0, 100)
            goalLabel.text = "Goal: ${counter.value.coerceAtLeast(0)} / $goal   ·   $progress%"
            goalLabel.visibility = View.VISIBLE
            goalProgress.setProgress(progress, true)
            goalProgress.visibility = View.VISIBLE
        }
        dailyGoalProgress.progressTintList = android.content.res.ColorStateList.valueOf(counterAccent)
        val dailyGoal = counter.dailyGoal
        if (dailyGoal == null) {
            dailyGoalLabel.visibility = View.GONE
            dailyGoalProgress.visibility = View.GONE
        } else {
            val todayProgress = ((todayTotal.coerceAtLeast(0L).toDouble() / dailyGoal.toDouble()) * 100)
                .toInt().coerceIn(0, 100)
            dailyGoalLabel.text = "Today: ${todayTotal.coerceAtLeast(0L)} / $dailyGoal   ·   $todayProgress%"
            dailyGoalLabel.setTextColor(counterAccent)
            dailyGoalLabel.visibility = View.VISIBLE
            dailyGoalProgress.setProgress(todayProgress, true)
            dailyGoalProgress.visibility = View.VISIBLE
        }
        val undoCount = currentCounter().undoStack.size
        undoButton.text = if (undoCount > 0) "Undo ($undoCount)" else "Undo"
        undoButton.contentDescription = if (undoCount > 0) "Undo last change, $undoCount available" else "No count changes to undo"
        undoButton.isEnabled = undoCount > 0
        undoButton.alpha = if (undoButton.isEnabled) 1f else 0.5f
        val redoCount = counter.redoStack.size
        redoButton.text = if (redoCount > 0) "Redo ($redoCount)" else "Redo"
        redoButton.contentDescription = if (redoCount > 0) "Redo last undone change, $redoCount available" else "No changes to redo"
        redoButton.isEnabled = redoCount > 0
        redoButton.alpha = if (redoButton.isEnabled) 1f else 0.5f
        renderCounterList()
        CounterWidgetProvider.refreshAll(this)
    }

    private fun renderCounterList() {
        if (!::counterListContainer.isInitialized) return
        counterListContainer.removeAllViews()
        val query = counterSearchQuery.trim()
        val shown = counters.sortedByDescending { it.pinned }
            .filter { query.isEmpty() || it.name.contains(query, ignoreCase = true) }
        if (shown.isEmpty()) {
            counterListContainer.addView(TextView(this).apply {
                text = if (counters.isEmpty()) "No counters yet." else "No counters match ‘$query’."
                textSize = 14f
                setTextColor(secondaryTextColor())
                gravity = Gravity.CENTER
                setPadding(0, dp(18), 0, dp(18))
            }, matchWrap())
            return
        }
        shown.forEach { item ->
            val selected = item.id == activeCounterId
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(4), dp(16), dp(4))
                background = rounded(if (selected) accentSurfaceColor() else surfaceColor(), dp(16))
                isClickable = true
                isFocusable = true
                contentDescription = "${item.name}, count ${item.value}${if (item.pinned) ", pinned" else ""}${if (selected) ", selected" else ""}. Tap to switch."
                setOnClickListener {
                    activeCounterId = item.id
                    stepSize = item.step
                    getPreferences(MODE_PRIVATE).edit().putInt(STEP_KEY, stepSize).apply()
                    saveCounters()
                    renderCounter()
                }
            }
            val name = TextView(this).apply {
                val urduName = containsUrduScript(item.name)
                text = if (urduName) "${item.name}${if (item.pinned) "  ★" else ""}"
                    else "${if (item.pinned) "★  " else ""}${item.name}${if (selected) "  ·  Active" else ""}"
                textSize = 14f
                typeface = Typeface.create(if (urduName) "serif" else "sans-serif-medium", if (urduName) Typeface.BOLD else Typeface.NORMAL)
                textSize = if (urduName) 17f else 14f
                textDirection = if (urduName) View.TEXT_DIRECTION_RTL else View.TEXT_DIRECTION_LTR
                setTextColor(if (selected) accentColor() else primaryTextColor())
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            row.addView(name, LinearLayout.LayoutParams(0, dp(48), 1f))
            row.addView(TextView(this).apply {
                text = item.value.toString()
                textSize = 16f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(primaryTextColor())
                gravity = Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(-2, dp(48)))
            counterListContainer.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(7)
            })
        }
    }

    private fun recordCountChange(counter: Counter, oldValue: Int, newValue: Int) {
        if (oldValue == newValue) return
        counter.history.add(CountEntry(newValue.toLong() - oldValue.toLong(), newValue, System.currentTimeMillis()))
        while (counter.history.size > 100) counter.history.removeAt(0)
    }

    private fun changeSummary(entries: List<CountEntry>): String {
        val increases = entries.filter { it.delta > 0 }.sumOf { it.delta }
        val decreases = entries.filter { it.delta < 0 }.sumOf { -it.delta }
        return "+$increases / −$decreases (${entries.size} changes)"
    }

    private fun activityStreakDays(counter: Counter): Int {
        val activeDays = counter.history.map { entry ->
            Calendar.getInstance().apply {
                timeInMillis = entry.time
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.let { it.get(Calendar.YEAR) * 1000 + it.get(Calendar.DAY_OF_YEAR) }
        }.toSet()
        val cursor = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val todayKey = cursor.get(Calendar.YEAR) * 1000 + cursor.get(Calendar.DAY_OF_YEAR)
        if (todayKey !in activeDays) cursor.add(Calendar.DAY_OF_YEAR, -1)
        var streak = 0
        for (day in 0 until 100) {
            val key = cursor.get(Calendar.YEAR) * 1000 + cursor.get(Calendar.DAY_OF_YEAR)
            if (key !in activeDays) break
            streak++
            cursor.add(Calendar.DAY_OF_YEAR, -1)
        }
        return streak
    }

    private fun showHistoryAndStats() {
        val counter = currentCounter()
        val startOfToday = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val today = counter.history.filter { it.time >= startOfToday }
        val startOfWeek = Calendar.getInstance().apply {
            timeInMillis = startOfToday
            add(Calendar.DAY_OF_YEAR, -6)
        }.timeInMillis
        val week = counter.history.filter { it.time >= startOfWeek }
        val dateFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        val recent = counter.history.asReversed().take(20).joinToString("\n") { entry ->
            val change = if (entry.delta > 0) "+${entry.delta}" else entry.delta.toString()
            "${dateFormat.format(Date(entry.time))}  ·  $change  →  ${entry.value}"
        }.ifBlank { "No count changes recorded yet." }
        val dailyProgress = today.sumOf { it.delta }.coerceAtLeast(0L)
        val details = "Today: ${changeSummary(today)}\n" +
            "Daily target: ${counter.dailyGoal?.let { "$dailyProgress / $it" } ?: "Not set"}\n" +
            "Last 7 days: ${changeSummary(week)}\n" +
            "Activity streak: ${activityStreakDays(counter)} consecutive days\n" +
            "This session: ${counter.value.toLong() - (sessionStartValues[counter.id] ?: counter.value).toLong()} net change\n" +
            "Saved history: ${changeSummary(counter.history)} (up to 100 entries)\n" +
            "Current count: ${counter.value}\n" +
            "Showing the latest ${minOf(20, counter.history.size)} saved changes.\n\n$recent"
        val builder = dialogBuilder()
            .setTitle("${counter.name} · History & stats")
            .setMessage(details)
            .setPositiveButton("Done", null)
        if (counter.history.isNotEmpty()) {
            builder.setNegativeButton("Clear history") { _, _ ->
                dialogBuilder()
                    .setTitle("Clear ${counter.name} history?")
                    .setMessage("This removes saved activity entries. The current count will not change.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear") { _, _ ->
                        counter.history.clear()
                        saveCounters()
                        Toast.makeText(this, "History cleared. Count unchanged.", Toast.LENGTH_SHORT).show()
                    }
                    .show()
            }
        }
        builder.show()
    }

    private fun exportHistoryCsv() {
        if (counters.all { it.history.isEmpty() }) {
            Toast.makeText(this, "No count history to export yet.", Toast.LENGTH_SHORT).show()
            return
        }
        exportHistoryLauncher.launch("Number-Counter-history.csv")
    }

    private fun csvField(value: String) = "\"${value.replace("\"", "\"\"")}\""

    private fun writeHistoryCsv(uri: Uri) {
        runCatching {
            val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
            val writer = (contentResolver.openOutputStream(uri) ?: error("Could not open CSV destination"))
                .bufferedWriter(Charsets.UTF_8)
            writer.use {
                it.appendLine("counter,timestamp,change,current_value,goal_at_export")
                counters.flatMap { counter -> counter.history.map { entry -> counter to entry } }
                    .sortedBy { it.second.time }
                    .forEach { (counter, entry) ->
                        val goal = counter.goal?.toString().orEmpty()
                        val change = if (entry.delta > 0) "+${entry.delta}" else entry.delta.toString()
                        it.appendLine(listOf(
                            csvField(counter.name),
                            csvField(dateFormat.format(Date(entry.time))),
                            csvField(change),
                            entry.value.toString(),
                            goal
                        ).joinToString(","))
                    }
            }
        }.onSuccess {
            Toast.makeText(this, "History CSV exported.", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Could not export the history CSV.", Toast.LENGTH_LONG).show()
        }
    }

    private fun showBackupOptions() {
        dialogBuilder()
            .setTitle("Offline counter backup")
            .setMessage("Export your counters and settings to a JSON file, or restore them later. No account or server is used.")
            .setNegativeButton("Import backup") { _, _ ->
                importBackupLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
            }
            .setPositiveButton("Export backup") { _, _ ->
                exportBackupLauncher.launch("Number-Counter-backup.json")
            }
            .show()
    }

    private fun writeBackupFile(uri: Uri) {
        runCatching {
            val document = JSONObject().apply {
                put("format", BACKUP_FORMAT)
                put("formatVersion", BACKUP_VERSION)
                put("exportedAt", System.currentTimeMillis())
                put("activeCounterId", activeCounterId)
                put("counters", countersAsJson())
                put("settings", JSONObject().apply {
                    put("hapticsEnabled", hapticsEnabled)
                    put("soundFeedbackEnabled", soundFeedbackEnabled)
                    put("soundStyle", soundStyle)
                    put("darkMode", darkMode)
                    put("keepScreenOn", keepScreenOn)
                })
            }
            val output = contentResolver.openOutputStream(uri) ?: error("Could not open backup destination")
            output.bufferedWriter(Charsets.UTF_8).use { it.write(document.toString(2)) }
        }.onSuccess {
            Toast.makeText(this, "Backup exported.", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Could not write the backup file.", Toast.LENGTH_LONG).show()
        }
    }

    private fun readBackupFile(uri: Uri) {
        val result = runCatching {
            val input = contentResolver.openInputStream(uri) ?: error("Could not open backup")
            val contents = input.bufferedReader(Charsets.UTF_8).use { reader ->
                val text = StringBuilder()
                val buffer = CharArray(8_192)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    require(text.length + count <= MAX_BACKUP_CHARS) { "Backup is too large" }
                    text.append(buffer, 0, count)
                }
                text.toString()
            }
            val document = JSONObject(contents)
            require(document.optString("format") == BACKUP_FORMAT) { "Not a Number Counter backup" }
            require(document.optInt("formatVersion", -1) == BACKUP_VERSION) { "Unsupported backup format" }
            val source = document.optJSONArray("counters") ?: error("Backup has no counters")
            require(source.length() in 1..MAX_COUNTERS) { "Backup counter count is invalid" }
            val restoredCounters = mutableListOf<Counter>()
            val usedIds = mutableSetOf<Long>()
            for (index in 0 until source.length()) {
                val item = source.optJSONObject(index) ?: continue
                var id = item.optLong("id", index + 1L).coerceAtLeast(1L)
                if (!usedIds.add(id)) {
                    id = (usedIds.maxOrNull() ?: 0L) + 1L
                    usedIds.add(id)
                }
                val name = item.optString("name", "Counter ${index + 1}").trim()
                    .take(32).ifBlank { "Counter ${index + 1}" }
                val goal = item.optInt("goal", 0).takeIf { it > 0 }
                val dailyGoal = item.optInt("dailyGoal", 0).takeIf { it > 0 }
                val tasbeehRound = item.optInt("tasbeehRound", 0).takeIf { it in 1..1_000_000 }
                val step = item.optInt("step", 1).coerceIn(1, 1_000_000)
                val history = mutableListOf<CountEntry>()
                val savedHistory = item.optJSONArray("history")
                if (savedHistory != null) {
                    val firstIndex = (savedHistory.length() - 100).coerceAtLeast(0)
                    for (historyIndex in firstIndex until savedHistory.length()) {
                        val entry = savedHistory.optJSONObject(historyIndex) ?: continue
                        val time = entry.optLong("time", 0L)
                        if (time > 0L) {
                            history.add(CountEntry(entry.optLong("delta", 0L), entry.optInt("value", 0), time))
                        }
                    }
                }
                val undoStack = mutableListOf<Int>()
                val savedUndo = item.optJSONArray("undoStack")
                if (savedUndo != null) {
                    val firstUndo = (savedUndo.length() - 20).coerceAtLeast(0)
                    for (undoIndex in firstUndo until savedUndo.length()) {
                        undoStack.add(savedUndo.optInt(undoIndex, 0))
                    }
                }
                val redoStack = mutableListOf<Int>()
                val savedRedo = item.optJSONArray("redoStack")
                if (savedRedo != null) {
                    val firstRedo = (savedRedo.length() - 20).coerceAtLeast(0)
                    for (redoIndex in firstRedo until savedRedo.length()) {
                        redoStack.add(savedRedo.optInt(redoIndex, 0))
                    }
                }
                restoredCounters.add(Counter(
                    id, name, item.optInt("value", 0), goal, step, history,
                    item.optInt("colorIndex", index % COUNTER_COLORS.size).coerceIn(0, COUNTER_COLORS.lastIndex),
                    item.optBoolean("pinned", false), undoStack, dailyGoal, redoStack, tasbeehRound
                ))
            }
            require(restoredCounters.isNotEmpty()) { "Backup contains no usable counters" }
            val settings = document.optJSONObject("settings") ?: JSONObject()
            ImportedBackup(
                counters = restoredCounters,
                activeCounterId = document.optLong("activeCounterId", restoredCounters.first().id),
                hapticsEnabled = settings.optBoolean("hapticsEnabled", hapticsEnabled),
                soundFeedbackEnabled = settings.optBoolean("soundFeedbackEnabled", soundFeedbackEnabled),
                soundStyle = settings.optInt("soundStyle", soundStyle).coerceIn(0, 1),
                darkMode = settings.optBoolean("darkMode", darkMode),
                keepScreenOn = settings.optBoolean("keepScreenOn", keepScreenOn)
            )
        }
        result.onSuccess { backup -> confirmBackupRestore(backup) }
            .onFailure {
                Toast.makeText(this, "That file is not a valid Number Counter backup.", Toast.LENGTH_LONG).show()
            }
    }

    private fun confirmBackupRestore(backup: ImportedBackup) {
        pendingImport = backup
        dialogBuilder()
            .setTitle("Restore counter backup?")
            .setMessage("This will replace the ${counters.size} counters currently on this device with ${backup.counters.size} counters from the selected backup.")
            .setNegativeButton("Cancel") { _, _ -> pendingImport = null }
            .setPositiveButton("Restore") { _, _ ->
                val selectedBackup = pendingImport ?: return@setPositiveButton
                pendingImport = null
                counters.clear()
                counters.addAll(selectedBackup.counters)
                sessionStartValues.clear()
                counters.forEach { sessionStartValues[it.id] = it.value }
                activeCounterId = counters.firstOrNull { it.id == selectedBackup.activeCounterId }?.id ?: counters.first().id
                stepSize = currentCounter().step
                hapticsEnabled = selectedBackup.hapticsEnabled
                soundFeedbackEnabled = selectedBackup.soundFeedbackEnabled
                soundStyle = selectedBackup.soundStyle
                darkMode = selectedBackup.darkMode
                keepScreenOn = selectedBackup.keepScreenOn
                updateKeepScreenOnFlag()
                getPreferences(MODE_PRIVATE).edit()
                    .putBoolean(HAPTICS_KEY, hapticsEnabled)
                    .putBoolean(SOUND_ENABLED_KEY, soundFeedbackEnabled)
                    .putInt(SOUND_STYLE_KEY, soundStyle)
                    .putBoolean(DARK_MODE_KEY, darkMode)
                    .putBoolean(KEEP_SCREEN_ON_KEY, keepScreenOn)
                    .putInt(STEP_KEY, stepSize)
                    .apply()
                saveCounters()
                Toast.makeText(this, "Backup restored.", Toast.LENGTH_SHORT).show()
                window.decorView.post { recreate() }
            }
            .show()
    }

    private fun shareCounterSummary() {
        val summary = buildString {
            appendLine("Number Counter summary")
            counters.forEach { counter ->
                append("${counter.name}: ${counter.value}")
                counter.goal?.let { append(" / goal $it") }
                counter.dailyGoal?.let { append(" / daily target $it") }
                counter.tasbeehRound?.let { append(" / Tasbeeh cycle $it") }
                appendLine()
            }
        }.trim()
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "My counter summary")
            putExtra(Intent.EXTRA_TEXT, summary)
        }
        startActivity(Intent.createChooser(shareIntent, "Share counter summary"))
    }

    private fun openPrivacyPolicy() {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL)))
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    private fun rippleBackground(color: Int, radius: Int) = android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(if (darkMode) Color.rgb(52, 116, 118) else Color.rgb(191, 224, 223)),
        rounded(color, radius),
        rounded(Color.WHITE, radius)
    )

    private fun cardSurface(radius: Int) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(if (darkMode) Color.rgb(20, 48, 51) else Color.WHITE, surfaceColor())
    ).apply {
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), if (darkMode) Color.rgb(37, 71, 73) else Color.rgb(226, 235, 235))
    }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
}
