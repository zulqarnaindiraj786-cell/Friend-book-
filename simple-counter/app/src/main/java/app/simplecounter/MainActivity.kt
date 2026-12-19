package app.simplecounter

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private companion object {
        const val PRIVACY_POLICY_URL = "https://telegra.ph/Privacy-Policy-for-Number-Counter-12-17"
    }

    private var count = 0
    private var hapticsEnabled = true
    private lateinit var number: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(246, 247, 251)
        window.navigationBarColor = Color.rgb(246, 247, 251)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
            View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        hapticsEnabled = getPreferences(MODE_PRIVATE).getBoolean("haptics_enabled", true)
        buildScreen()
    }

    private fun buildScreen() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(24), dp(28), dp(24))
            setBackgroundColor(Color.rgb(246, 247, 251))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "Simple Counter"
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.rgb(65, 74, 98))
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(title, LinearLayout.LayoutParams(0, dp(48), 1f))
        val settings = TextView(this).apply {
            text = "⚙"
            textSize = 23f
            setTextColor(Color.rgb(65, 74, 98))
            gravity = Gravity.CENTER
            contentDescription = "Settings"
            isClickable = true
            isFocusable = true
            setOnClickListener { showSettings() }
        }
        header.addView(settings, LinearLayout.LayoutParams(dp(48), dp(48)))
        page.addView(header, matchWrap())

        number = TextView(this).apply {
            text = count.toString()
            textSize = 88f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            setTextColor(Color.rgb(28, 37, 63))
            gravity = Gravity.CENTER
            contentDescription = "Counter value: $count"
        }
        page.addView(number, LinearLayout.LayoutParams(-1, dp(180)).apply {
            topMargin = dp(20)
            bottomMargin = dp(26)
        })

        val plus = Button(this).apply {
            text = "+"
            textSize = 38f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = rounded(Color.rgb(49, 87, 213), dp(24))
            minHeight = dp(84)
            stateListAnimator = null
            setOnClickListener { tap(this) { count++ } }
        }
        page.addView(plus, LinearLayout.LayoutParams(-1, dp(88)))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val minus = Button(this).apply {
            text = "−"
            textSize = 28f
            isAllCaps = false
            setTextColor(Color.rgb(40, 50, 76))
            background = rounded(Color.WHITE, dp(20))
            stateListAnimator = null
            setOnClickListener { tap(this) { count-- } }
        }
        val reset = Button(this).apply {
            text = "Reset"
            textSize = 17f
            isAllCaps = false
            setTextColor(Color.rgb(49, 87, 213))
            background = rounded(Color.rgb(232, 237, 253), dp(20))
            stateListAnimator = null
            setOnClickListener { tap(this) { count = 0 } }
        }
        controls.addView(minus, LinearLayout.LayoutParams(0, dp(64), 1f).apply {
            marginEnd = dp(10)
        })
        controls.addView(reset, LinearLayout.LayoutParams(0, dp(64), 1f).apply {
            marginStart = dp(10)
        })
        page.addView(controls, LinearLayout.LayoutParams(-1, dp(64)).apply {
            topMargin = dp(18)
        })

        val privacyPolicy = TextView(this).apply {
            text = "Privacy Policy"
            textSize = 14f
            setTextColor(Color.rgb(49, 87, 213))
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL)))
            }
        }
        page.addView(privacyPolicy, LinearLayout.LayoutParams(-1, dp(48)).apply {
            topMargin = dp(16)
        })

        setContentView(page)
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
                getPreferences(MODE_PRIVATE).edit().putBoolean("haptics_enabled", enabled).apply()
            }
        }
        content.addView(haptics, matchWrap())
        val about = TextView(this).apply {
            text = "Number Counter  •  Version 1.0\nWorks offline. Your count stays on this screen and is not collected."
            textSize = 14f
            setTextColor(Color.rgb(93, 101, 122))
            setPadding(0, dp(12), 0, dp(12))
        }
        content.addView(about, matchWrap())
        val privacy = TextView(this).apply {
            text = "View Privacy Policy"
            textSize = 15f
            setTextColor(Color.rgb(49, 87, 213))
            isClickable = true
            isFocusable = true
            setPadding(0, dp(8), 0, dp(8))
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL)))
            }
        }
        content.addView(privacy, matchWrap())
        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(content)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun tap(view: View, update: () -> Unit) {
        if (hapticsEnabled) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        update()
        number.text = count.toString()
        number.contentDescription = "Counter value: $count"
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
}
