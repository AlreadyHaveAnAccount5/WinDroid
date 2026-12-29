package run.w10m.app

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * A question as Windows asks one: across the whole width, in the middle, with the page behind it faded. [no] null: there is
 * nothing to decide, only to read. [refused] is also what Back means; a tap beside it means nothing, as in Windows.
 */
class Ask(
    private val activity: Activity,
    private val title: CharSequence?,
    private val message: CharSequence,
    private val yes: Int = android.R.string.ok,
    private val no: Int? = android.R.string.cancel,
    private val refused: () -> Unit = {},
    private val act: () -> Unit = {},
) : Dialog(activity, R.style.Ask) {
    private val look = Look(activity)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val window = window ?: return
        window.setLayout(MATCH_PARENT, MATCH_PARENT)
        window.setBackgroundDrawable(ColorDrawable(look.back and 0xFFFFFF or (0x99 shl 24)))
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        window.isNavigationBarContrastEnforced = false

        val first = look.button(yes) {
            dismiss()
            act()
        }
        val second = look.button(no ?: yes) { cancel() }
        if (no == null) second.visibility = TextView.GONE
        val box = look.column().apply {
            background = GradientDrawable().apply {
                setColor(look.dialog)
                setStroke(look.epx(1), look.colors.accent)
            }
            isClickable = true
            setPadding(look.epx(25), look.epx(24), look.epx(25), look.epx(25))
            if (title != null) addView(look.heading(title), look.full(0))
            addView(look.scroll(look.text().apply { text = message }).apply { isFillViewport = false }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f).apply { topMargin = look.epx(if (title != null) 12 else 4) })
            addView(look.pair(first, second), look.full(24))
        }
        setContentView(FrameLayout(activity).apply {
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(0, bars.top, 0, bars.bottom)
                insets
            }
            addView(box, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER))
        })
        setOnCancelListener { refused() }

        // The bars that the page has hidden stay hidden, and those that are there keep their colour.
        window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            Look.dress(this, look.colors.light)
            val now = activity.window.decorView.rootWindowInsets ?: return@apply
            for (bar in listOf(WindowInsets.Type.statusBars(), WindowInsets.Type.navigationBars())) if (!now.isVisible(bar)) hide(bar)
        }

        box.alpha = 0f
        box.scaleX = 1.05f
        box.scaleY = 1.05f
        box.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(250).setInterpolator(PathInterpolator(0f, 0f, 0f, 1f))
    }
}
