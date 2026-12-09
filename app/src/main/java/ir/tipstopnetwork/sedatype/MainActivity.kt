package ir.tipstopnetwork.sedatype

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import ir.tipstopnetwork.sedatype.speech.PlaceholderSpeechEngine
import ir.tipstopnetwork.sedatype.speech.SpeechEngine
import ir.tipstopnetwork.sedatype.theme.AuroraColors
import ir.tipstopnetwork.sedatype.theme.AuroraPalette

/**
 * Home / Setup screen (Stitch: «خانه و راه‌اندازی», dark + light).
 *
 * Persian RTL. Shows the 3-step setup checklist with *real* status for
 * steps 1–2 (read from system IME settings) and an honest placeholder
 * for step 3 (offline model download arrives with tinyasr in v0.2).
 * UI is built in code (same framework-only pattern as Nino Companion)
 * so both Aurora palettes can be applied without duplicating layouts.
 */
class MainActivity : Activity() {

    private val speechEngine: SpeechEngine = PlaceholderSpeechEngine()
    private lateinit var palette: AuroraPalette

    private lateinit var step1Status: TextView
    private lateinit var step2Status: TextView
    private lateinit var step3Status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = if (isNightMode()) AuroraColors.Dark else AuroraColors.Light
        buildUi()
    }

    override fun onResume() {
        super.onResume()
        refreshChecklist()
    }

    private fun isNightMode(): Boolean =
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    // ------------------------------------------------------------- UI

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(palette.background)
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }

        root.addView(TextView(this).apply {
            text = "صداتایپ"
            textSize = 32f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.onSurface)
        })
        root.addView(TextView(this).apply {
            text = "تایپ صوتی فارسی — کاملاً آفلاین و خصوصی"
            textSize = 14f
            setTextColor(palette.onSurfaceVariant)
            setPadding(0, dp(4), 0, dp(20))
        })

        step1Status = TextView(this)
        step2Status = TextView(this)
        step3Status = TextView(this)

        root.addView(stepCard(
            title = "۱) فعال‌کردن کیبورد صداتایپ",
            statusView = step1Status,
            buttonText = "بازکردن تنظیمات کیبورد",
            onClick = {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        ))
        root.addView(stepCard(
            title = "۲) انتخاب صداتایپ به‌عنوان کیبورد پیش‌فرض",
            statusView = step2Status,
            buttonText = "انتخاب کیبورد",
            onClick = { showInputMethodPicker() }
        ))
        root.addView(stepCard(
            title = "۳) دانلود مدل آفلاین فارسی (حدود ۲۹ مگابایت)",
            statusView = step3Status,
            buttonText = "دانلود مدل — به‌زودی",
            onClick = {
                Toast.makeText(
                    this,
                    "دانلود مدل با موتور tinyasr در نسخه ۰٫۲ می‌آید",
                    Toast.LENGTH_LONG
                ).show()
            }
        ))

        // Big glowing mic test button (hero component in DESIGN.md).
        // v0.1: placeholder only — no recording, no fake recognition.
        val mic = Button(this).apply {
            text = "🎤  تست دیکته"
            textSize = 18f
            setTextColor(android.graphics.Color.WHITE)
            background = roundedFill(palette.primaryContainer, 999)
            setOnClickListener {
                Toast.makeText(
                    this@MainActivity,
                    "تشخیص گفتار آفلاین هنوز فعال نیست — به‌زودی (نسخه ۰٫۲)",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        root.addView(mic, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(64)
        ).apply { topMargin = dp(20) })

        root.addView(TextView(this).apply {
            text = "نسخه ۰٫۱ — اسکلت اولیه؛ کیبورد متنی فارسی کار می‌کند، " +
                "موتور گفتار (tinyasr) در نسخه ۰٫۲ وصل می‌شود."
            textSize = 12f
            setTextColor(palette.outline)
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(palette.background)
            addView(root)
        })
    }

    private fun stepCard(
        title: String,
        statusView: TextView,
        buttonText: String,
        onClick: () -> Unit
    ): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = roundedFill(palette.surfaceContainerLow, 24, palette.glassEdge)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        card.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(palette.onSurface)
        })
        statusView.apply {
            textSize = 13f
            setPadding(0, dp(6), 0, dp(10))
        }
        card.addView(statusView)
        card.addView(Button(this).apply {
            text = buttonText
            setTextColor(palette.primary)
            background = roundedFill(palette.surfaceContainerHigh, 999, palette.glassEdge)
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) }
        // Returned view gets its LayoutParams when added by the caller via
        // addView(view) — set them here through a wrapper-free approach:
        card.layoutParams = lp
        return card
    }

    // --------------------------------------------------------- status

    private fun refreshChecklist() {
        if (!::step1Status.isInitialized) return

        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val myId = "$packageName/.ime.SedaTypeInputMethodService"
        val enabled = imm.enabledInputMethodList.any { it.id == myId }
        val isDefault = Settings.Secure.getString(
            contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD
        ) == myId

        setStatus(step1Status, enabled, "فعال است ✅", "هنوز فعال نشده")
        setStatus(step2Status, isDefault, "کیبورد پیش‌فرض است ✅", "هنوز انتخاب نشده")
        setStatus(
            step3Status,
            speechEngine.isModelDownloaded(),
            "مدل روی دستگاه است ✅",
            "مدل دانلود نشده — دانلود در نسخه ۰٫۲ فعال می‌شود"
        )
    }

    private fun setStatus(view: TextView, done: Boolean, doneText: String, todoText: String) {
        view.text = if (done) doneText else todoText
        view.setTextColor(if (done) palette.tertiary else palette.onSurfaceVariant)
    }

    private fun showInputMethodPicker() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showInputMethodPicker()
    }

    // --------------------------------------------------------- helpers

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun roundedFill(color: Int, cornerDp: Int, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(cornerDp).toFloat()
            setColor(color)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }
}
