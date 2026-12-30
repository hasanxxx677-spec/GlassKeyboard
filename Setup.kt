package com.glass.kb

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class Setup : Activity() {

    private lateinit var statusText: TextView

    private val backgroundColor = Color.rgb(12, 14, 19)
    private val cardColor = Color.rgb(25, 28, 36)
    private val accentColor = Color.rgb(145, 190, 255)
    private val secondaryText = Color.rgb(155, 163, 178)

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
        }

    private fun makeText(
        value: String,
        size: Float,
        color: Int,
        bold: Boolean = false
    ): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(null, Typeface.BOLD)
    }

    private fun makeButton(
        title: String,
        primary: Boolean,
        action: () -> Unit
    ): TextView = TextView(this).apply {
        text = title
        textSize = 15f
        gravity = Gravity.CENTER
        setTextColor(if (primary) Color.rgb(15, 20, 29) else Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD
        background = rounded(
            if (primary) accentColor else Color.rgb(42, 47, 59),
            17
        )
        setPadding(dp(18), dp(17), dp(18), dp(17))
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
        window.decorView.systemUiVisibility = 0

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(backgroundColor)
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(35), dp(24), dp(30))
        }

        content.addView(makeText("GLASS", 13f, accentColor, true))

        val title = makeText("Keyboard", 32f, Color.WHITE, true)
        title.setPadding(0, dp(5), 0, 0)
        content.addView(title)

        val subtitle = makeText(
            "Your keyboard, your style.",
            14f,
            secondaryText
        )
        subtitle.setPadding(0, dp(7), 0, dp(30))
        content.addView(subtitle)

        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(cardColor, 22)
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }

        statusCard.addView(
            makeText("KEYBOARD STATUS", 11f, secondaryText, true)
        )

        statusText = makeText("Checking status...", 19f, Color.WHITE, true)
        statusText.setPadding(0, dp(13), 0, dp(5))
        statusCard.addView(statusText)

        statusCard.addView(
            makeText(
                "Manage your keyboard activation from here.",
                13f,
                secondaryText
            )
        )

        content.addView(
            statusCard,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(28)
            }
        )

        content.addView(makeText("Get started", 21f, Color.WHITE, true))

        val description = makeText(
            "Follow these two steps to start using GlassKeyboard.",
            13f,
            secondaryText
        )
        description.setPadding(0, dp(7), 0, dp(20))
        content.addView(description)

        content.addView(
            makeButton("1. Enable GlassKeyboard", true) {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        )

        val secondButton = makeButton("2. Select GlassKeyboard", false) {
            val manager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            manager.showInputMethodPicker()
        }

        content.addView(
            secondButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(12)
            }
        )

        val footer = makeText(
            "GLASSKEYBOARD  •  MADE WITH CARE",
            10f,
            secondaryText
        )
        footer.gravity = Gravity.CENTER
        footer.setPadding(0, dp(40), 0, dp(10))
        content.addView(footer)

        scroll.addView(content)
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        )

        setContentView(root)
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::statusText.isInitialized) {
            refreshStatus()
        }
    }

    private fun refreshStatus() {
        val manager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val enabled = manager.enabledInputMethodList.any {
            it.packageName == packageName
        }

        statusText.text = if (enabled) {
            "Keyboard enabled"
        } else {
            "Keyboard not enabled"
        }
    }
}
