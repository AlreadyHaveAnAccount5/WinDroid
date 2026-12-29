package run.w10m.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** How to lift Android's limit of child processes, step by step. Goes on by itself when it sees that it is lifted. */
@SuppressLint("ViewConstructor")
class Guide(private val activity: Activity, private val limit: ChildLimit, private val start: () -> Unit, private val despite: () -> Unit) : ScrollView(activity) {
    private val page = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private var computer = false

    private val look = Look(activity)

    private fun dp(n: Int) = look.dp(n)

    init {
        background = look.page()
        isFillViewport = true
        visibility = GONE
        page.setPadding(dp(24), dp(88), dp(24), dp(48))
        addView(page)
    }

    fun show(yes: Boolean) {
        visibility = if (yes) VISIBLE else GONE
        if (yes) draw()
    }

    /** The user may have been in Android's settings. */
    fun look() {
        if (visibility != VISIBLE) return
        if (limit.lifted()) start() else draw()
    }

    private fun draw() {
        page.removeAllViews()
        text(R.string.limit_title, 23f, R.color.text, 0).typeface = Look.MEDIUM
        text(R.string.limit_why, 14.5f, R.color.text_soft, 12)
        if (!limit.computerOnly) {
            val seen = limit.developer()
            text(if (seen) R.string.limit_step1_done else R.string.limit_step1, 17f, if (seen) R.color.good else R.color.text, 28).typeface = Look.MEDIUM
            if (!seen) {
                text(R.string.limit_step1_how, 14.5f, R.color.text_soft, 4)
                button(R.string.limit_about, Look.Kind.MAIN) { open(Settings.ACTION_DEVICE_INFO_SETTINGS, "build_number") }
            }
            text(R.string.limit_step2, 17f, R.color.text, 28).typeface = Look.MEDIUM
            text(R.string.limit_step2_how, 14.5f, R.color.text_soft, 4)
            button(R.string.limit_developer, if (seen) Look.Kind.MAIN else Look.Kind.TONAL) { open(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "disable_phantom_process_monitor") }
        }
        if (limit.computerOnly || computer) commands() else button(R.string.limit_computer, Look.Kind.TONAL) {
            computer = true
            draw()
        }
        button(R.string.limit_despite, Look.Kind.PLAIN, despite)
        text(R.string.limit_despite_how, 13f, R.color.text_soft, 4)
    }

    private fun commands() {
        text(if (limit.computerOnly) R.string.limit_computer_only else R.string.limit_computer, 14.5f, R.color.text_soft, 24)
        if (listOf("xiaomi", "redmi", "poco").any { it in Build.MANUFACTURER.lowercase() }) text(R.string.limit_xiaomi, 14.5f, R.color.text_soft, 4)
        text(0, 12f, R.color.text, 8).apply {
            background = look.shape(look.color(R.color.card), 16)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            text = ChildLimit.COMMANDS
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        button(R.string.copy, Look.Kind.TONAL) {
            activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", ChildLimit.COMMANDS))
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(activity, R.string.copied, Toast.LENGTH_SHORT).show()
        }
        if (limit.computerOnly) button(R.string.limit_told, Look.Kind.MAIN) {
            limit.told = true
            start()
        }
    }

    /** `entry`: what Android's own Settings scrolls to and marks. Others do not know it and show the page from its top. */
    private fun open(page: String, entry: String) {
        runCatching { activity.startActivity(Intent(page).putExtra(":settings:fragment_args_key", entry)) }
            .onFailure { runCatching { activity.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
    }

    private fun text(what: Int, size: Float, color: Int, above: Int): TextView = TextView(activity).also {
        if (what != 0) it.setText(what)
        it.textSize = size
        it.setTextColor(look.color(color))
        page.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(above) })
    }

    private fun button(what: Int, kind: Look.Kind, tap: () -> Unit): View = look.button(kind).also {
        it.setText(what)
        it.setOnClickListener { tap() }
        page.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
    }
}
