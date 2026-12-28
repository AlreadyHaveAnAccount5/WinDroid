package run.w10m.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.provider.Settings
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** How to lift Android's limit of child processes, step by step. Goes on by itself when it sees that it is lifted. */
@SuppressLint("ViewConstructor")
class Guide(private val activity: Activity, private val limit: ChildLimit, private val start: () -> Unit, private val despite: () -> Unit) : ScrollView(activity) {
    private val page = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private var computer = false

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    init {
        setBackgroundColor(Color.BLACK)
        isFillViewport = true
        visibility = GONE
        page.setPadding(dp(24), dp(56), dp(24), dp(24))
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
        text(R.string.limit_title, 24f, Color.WHITE, 0).typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        text(R.string.limit_why, 15f, Color.LTGRAY, 16)
        if (!limit.computerOnly) {
            val seen = limit.developer()
            text(if (seen) R.string.limit_step1_done else R.string.limit_step1, 18f, if (seen) DONE else Color.WHITE, 28)
            if (!seen) {
                text(R.string.limit_step1_how, 15f, Color.LTGRAY, 4)
                button(R.string.limit_about) { open(Settings.ACTION_DEVICE_INFO_SETTINGS, "build_number") }
            }
            text(R.string.limit_step2, 18f, Color.WHITE, 28)
            text(R.string.limit_step2_how, 15f, Color.LTGRAY, 4)
            button(R.string.limit_developer) { open(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "disable_phantom_process_monitor") }
        }
        if (limit.computerOnly || computer) commands() else button(R.string.limit_computer) {
            computer = true
            draw()
        }
        button(R.string.limit_despite, despite)
        text(R.string.limit_despite_how, 13f, Color.GRAY, 4)
    }

    private fun commands() {
        text(if (limit.computerOnly) R.string.limit_computer_only else R.string.limit_computer, 15f, Color.LTGRAY, 24)
        if (listOf("xiaomi", "redmi", "poco").any { it in Build.MANUFACTURER.lowercase() }) text(R.string.limit_xiaomi, 15f, Color.LTGRAY, 4)
        text(0, 12f, Color.GREEN, 8).apply {
            text = ChildLimit.COMMANDS
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        button(R.string.copy) {
            activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", ChildLimit.COMMANDS))
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(activity, R.string.copied, Toast.LENGTH_SHORT).show()
        }
        if (limit.computerOnly) button(R.string.limit_told) {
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
        it.setTextColor(color)
        page.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(above) })
    }

    private fun button(what: Int, tap: () -> Unit): View = Button(activity).also {
        it.setText(what)
        it.isAllCaps = false
        it.setOnClickListener { tap() }
        page.addView(it, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(10) })
    }

    private companion object {
        val DONE = Color.rgb(0x60, 0xC0, 0x60)
    }
}
