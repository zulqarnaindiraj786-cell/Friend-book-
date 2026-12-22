package app.simplecounter

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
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

class MainActivity : Activity() {
    private companion object {
        const val PRIVACY_POLICY_URL = "https://telegra.ph/Privacy-Policy-for-Number-Counter-12-17"
        const val COUNTERS_KEY = "saved_counters_v1"
        const val ACTIVE_COUNTER_KEY = "active_counter_v1"
        const val HAPTICS_KEY = "haptics_enabled"
        const val SOUND_ENABLED_KEY = "sound_feedback_enabled"
        const val SOUND_STYLE_KEY = "sound_feedback_style"
        const val STEP_KEY = "count_step"
        const val DARK_MODE_KEY = "dark_mode"
        const val MAX_COUNTERS = 20
    }

    private data class Counter(
        val id: Long,
        var name: String,
        var value: Int,
        var goal: Int? = null,
        var step: Int = 1
    )

    private val counters = mutableListOf<Counter>()
    private var nextCounterId = 1L
    private var activeCounterId = 0L
    private var hapticsEnabled = true
    private var soundFeedbackEnabled = true
    private var soundStyle = 0
    private var soundPool: SoundPool? = null
    private var soundIds = IntArray(0)
    private val loadedSoundIds = mutableSetOf<Int>()
    private var darkMode = false
    private var stepSize = 1
    private var previousValue: Int? = null

    private lateinit var number: TextView
    private lateinit var activeCounterLabel: TextView
    private lateinit var stepLabel: TextView
    private lateinit var goalLabel: TextView
    private lateinit var goalProgress: ProgressBar
    private lateinit var undoButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadLocalSettingsAndCounters()
        initializeSoundEffects()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        applySystemBars()
        buildScreen()
        renderCounter()
    }

    private fun applySystemBars() {
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = !darkMode
        insetsController.isAppearanceLightNavigationBars = !darkMode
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

    private fun pageColor() = if (darkMode) Color.rgb(18, 23, 35) else Color.rgb(246, 247, 251)
    private fun primaryTextColor() = if (darkMode) Color.rgb(241, 244, 250) else Color.rgb(28, 37, 63)
    private fun secondaryTextColor() = if (darkMode) Color.rgb(177, 187, 205) else Color.rgb(93, 101, 122)
    private fun accentColor() = if (darkMode) Color.rgb(140, 166, 255) else Color.rgb(49, 87, 213)
    private fun accentSurfaceColor() = if (darkMode) Color.rgb(37, 48, 76) else Color.rgb(232, 237, 253)
    private fun surfaceColor() = if (darkMode) Color.rgb(34, 41, 56) else Color.WHITE
    private fun dialogBuilder() = AlertDialog.Builder(
        this,
        if (darkMode) R.style.CounterAlertDialogDark else R.style.CounterAlertDialogLight
    )

    private fun loadLocalSettingsAndCounters() {
        val prefs = getPreferences(MODE_PRIVATE)
        hapticsEnabled = prefs.getBoolean(HAPTICS_KEY, true)
        soundFeedbackEnabled = prefs.getBoolean(SOUND_ENABLED_KEY, true)
        soundStyle = prefs.getInt(SOUND_STYLE_KEY, 0).coerceIn(0, 1)
        darkMode = prefs.getBoolean(DARK_MODE_KEY, false)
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
                    if (id > 0 && name.isNotBlank()) {
                        counters.add(Counter(id, name, item.optInt("value", 0), goal, item.optInt("step", stepSize).coerceIn(1, 1_000_000)))
                    }
                }
            }
        }
        if (counters.isEmpty()) counters.add(Counter(1L, "Counter 1", 0))
        nextCounterId = (counters.maxOfOrNull { it.id } ?: 0L) + 1L
        val requestedId = prefs.getLong(ACTIVE_COUNTER_KEY, counters.first().id)
        activeCounterId = counters.firstOrNull { it.id == requestedId }?.id ?: counters.first().id
        stepSize = currentCounter().step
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
        val title = TextView(this).apply {
            text = "Number Counter"
            textSize = 20f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(primaryTextColor())
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(title, LinearLayout.LayoutParams(0, dp(48), 1f))
        val settings = TextView(this).apply {
            text = "⚙"
            textSize = 23f
            setTextColor(secondaryTextColor())
            gravity = Gravity.CENTER
            contentDescription = "Settings"
            isClickable = true
            isFocusable = true
            setOnClickListener { showSettings() }
        }
        header.addView(settings, LinearLayout.LayoutParams(dp(48), dp(48)))
        page.addView(header, matchWrap())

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
        page.addView(activeCounterLabel, LinearLayout.LayoutParams(-1, dp(44)).apply {
            topMargin = dp(8)
        })

        number = TextView(this).apply {
            textSize = 84f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(primaryTextColor())
            gravity = Gravity.CENTER
            contentDescription = "Counter value"
        }
        page.addView(number, LinearLayout.LayoutParams(-1, dp(156)).apply {
            topMargin = dp(12)
            bottomMargin = dp(8)
        })

        goalLabel = TextView(this).apply {
            textSize = 13f
            setTextColor(accentColor())
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        page.addView(goalLabel, LinearLayout.LayoutParams(-1, dp(24)).apply {
            topMargin = dp(2)
        })
        goalProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(accentColor())
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(if (darkMode) Color.rgb(64, 73, 90) else Color.rgb(220, 226, 240))
            visibility = View.GONE
        }
        page.addView(goalProgress, LinearLayout.LayoutParams(-1, dp(6)).apply {
            bottomMargin = dp(6)
        })

        stepLabel = TextView(this).apply {
            textSize = 13f
            setTextColor(secondaryTextColor())
            gravity = Gravity.CENTER
        }
        page.addView(stepLabel, LinearLayout.LayoutParams(-1, dp(30)))

        val plus = Button(this).apply {
            text = "+"
            textSize = 38f
            isAllCaps = false
            setTextColor(Color.WHITE)
            contentDescription = "Increase count"
            background = rounded(if (darkMode) Color.rgb(71, 103, 218) else Color.rgb(49, 87, 213), dp(24))
            minHeight = dp(76)
            stateListAnimator = null
            setOnClickListener { changeCount(stepSize) }
        }
        page.addView(plus, LinearLayout.LayoutParams(-1, dp(80)).apply {
            topMargin = dp(8)
        })

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val minus = makeControlButton("−", "Decrease count") { changeCount(-stepSize) }
        undoButton = makeControlButton("Undo", "Undo last change") { undoLastChange() }
        val reset = makeControlButton("Reset", "Reset current counter") { confirmReset() }
        controls.addView(minus, LinearLayout.LayoutParams(0, dp(58), 1f).apply { marginEnd = dp(6) })
        controls.addView(undoButton, LinearLayout.LayoutParams(0, dp(58), 1f).apply {
            marginStart = dp(6)
            marginEnd = dp(6)
        })
        controls.addView(reset, LinearLayout.LayoutParams(0, dp(58), 1f).apply { marginStart = dp(6) })
        page.addView(controls, LinearLayout.LayoutParams(-1, dp(58)).apply { topMargin = dp(14) })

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
        setContentView(page)
    }

    private fun makeControlButton(label: String, description: String, action: () -> Unit) =
        Button(this).apply {
            text = label
            textSize = if (label == "Undo") 14f else 17f
            isAllCaps = false
            setTextColor(primaryTextColor())
            contentDescription = description
            background = rounded(surfaceColor(), dp(18))
            stateListAnimator = null
            setOnClickListener { action() }
        }

    private fun showCounterChooser() {
        val labels = counters.map { "${it.name}   ·   ${it.value}" }.toTypedArray()
        dialogBuilder()
            .setTitle("Choose a counter")
            .setItems(labels) { _, selected ->
                activeCounterId = counters[selected].id
                stepSize = currentCounter().step
                previousValue = null
                saveCounters()
                renderCounter()
            }
            .setNeutralButton("Add counter") { _, _ -> addCounter() }
            .setPositiveButton("Manage") { _, _ -> showManageCounters() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showManageCounters() {
        val actions = mutableListOf("Add another counter", "Rename current counter", "Set a target", "Share counter summary")
        if (currentCounter().goal != null) actions.add("Clear target")
        if (counters.size > 1) actions.add("Delete current counter")
        dialogBuilder()
            .setTitle("Manage counters")
            .setItems(actions.toTypedArray()) { _, selected ->
                when (actions[selected]) {
                    "Add another counter" -> addCounter()
                    "Rename current counter" -> showRenameCounter()
                    "Set a target" -> showSetTarget()
                    "Share counter summary" -> shareCounterSummary()
                    "Clear target" -> clearTarget()
                    "Delete current counter" -> confirmDeleteCounter()
                }
            }
            .setNegativeButton("Close", null)
            .show()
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

    private fun clearTarget() {
        currentCounter().goal = null
        saveCounters()
        renderCounter()
    }

    private fun addCounter() {
        if (counters.size >= MAX_COUNTERS) {
            Toast.makeText(this, "You can create up to $MAX_COUNTERS counters.", Toast.LENGTH_SHORT).show()
            return
        }
        val id = nextCounterId++
        counters.add(Counter(id, "Counter $id", 0, step = stepSize))
        activeCounterId = id
        previousValue = null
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
                activeCounterId = counters.first().id
                stepSize = currentCounter().step
                previousValue = null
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
        val haptics = CheckBox(this).apply {
            text = "Haptic feedback on button taps"
            isChecked = hapticsEnabled
            setOnCheckedChangeListener { _, enabled ->
                hapticsEnabled = enabled
                getPreferences(MODE_PRIVATE).edit().putBoolean(HAPTICS_KEY, enabled).apply()
            }
        }
        haptics.setTextColor(primaryTextColor())
        haptics.buttonTintList = android.content.res.ColorStateList.valueOf(accentColor())
        content.addView(haptics, matchWrap())

        val soundFeedback = CheckBox(this).apply {
            text = "Sound feedback on count taps"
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

        var requestedDarkMode = darkMode
        val darkTheme = CheckBox(this).apply {
            text = "Dark mode"
            isChecked = darkMode
            setTextColor(primaryTextColor())
            buttonTintList = android.content.res.ColorStateList.valueOf(accentColor())
            setOnCheckedChangeListener { _, enabled -> requestedDarkMode = enabled }
        }
        content.addView(darkTheme, matchWrap())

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

        val about = TextView(this).apply {
            text = "Number Counter  •  Version 2.0\nWorks offline. Counters, targets, and settings stay on this device."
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

        val settingsDialog = dialogBuilder()
            .setTitle("Settings")
            .setView(content)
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

    private fun changeCount(delta: Int) {
        val counter = currentCounter()
        val oldValue = counter.value
        previousValue = oldValue
        counter.value = (counter.value.toLong() + delta.toLong())
            .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
        if (hapticsEnabled) window.decorView.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        playTapSound()
        if (counter.goal != null && oldValue < counter.goal!! && counter.value >= counter.goal!!) {
            Toast.makeText(this, "${counter.name} target reached!", Toast.LENGTH_SHORT).show()
            if (soundFeedbackEnabled) playSound(2, 0.85f)
        }
        saveCounters()
        renderCounter()
    }

    private fun undoLastChange() {
        val previous = previousValue ?: return
        currentCounter().value = previous
        previousValue = null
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
                previousValue = currentCounter().value
                currentCounter().value = 0
                saveCounters()
                renderCounter()
            }
            .show()
    }

    private fun currentCounter() = counters.first { it.id == activeCounterId }

    private fun saveCounters() {
        val array = JSONArray()
        counters.forEach { counter ->
            array.put(JSONObject().apply {
                put("id", counter.id)
                put("name", counter.name)
                put("value", counter.value)
                put("step", counter.step)
                counter.goal?.let { put("goal", it) }
            })
        }
        getPreferences(MODE_PRIVATE).edit()
            .putString(COUNTERS_KEY, array.toString())
            .putLong(ACTIVE_COUNTER_KEY, activeCounterId)
            .apply()
    }

    private fun renderCounter() {
        val counter = currentCounter()
        activeCounterLabel.text = "${counter.name}   ▾"
        activeCounterLabel.contentDescription = "${counter.name}, tap to choose a counter"
        number.text = counter.value.toString()
        number.contentDescription = "${counter.name}, count ${counter.value}"
        stepLabel.text = "Each tap changes the count by $stepSize"
        val goal = counter.goal
        if (goal == null) {
            goalLabel.visibility = View.GONE
            goalProgress.visibility = View.GONE
        } else {
            val progress = ((counter.value.coerceAtLeast(0).toDouble() / goal.toDouble()) * 100)
                .toInt().coerceIn(0, 100)
            goalLabel.text = "Goal: ${counter.value.coerceAtLeast(0)} / $goal   ·   $progress%"
            goalLabel.visibility = View.VISIBLE
            goalProgress.progress = progress
            goalProgress.visibility = View.VISIBLE
        }
        undoButton.isEnabled = previousValue != null
        undoButton.alpha = if (undoButton.isEnabled) 1f else 0.5f
    }

    private fun shareCounterSummary() {
        val summary = buildString {
            appendLine("Number Counter summary")
            counters.forEach { counter ->
                append("${counter.name}: ${counter.value}")
                counter.goal?.let { append(" / goal $it") }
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

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
}
