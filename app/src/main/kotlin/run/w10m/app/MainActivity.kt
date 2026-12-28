package run.w10m.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.util.Locale

/** The screen of Windows; before it is there, how far it is; and the log over both. */
class MainActivity : Activity() {
    private lateinit var session: Session
    private lateinit var screen: Screen
    private lateinit var panel: LinearLayout
    private lateinit var title: TextView
    private lateinit var hint: TextView
    private lateinit var bar: ProgressBar
    private lateinit var download: Button
    private lateinit var pick: Button
    private lateinit var retry: Button
    private lateinit var other: Button
    private lateinit var guide: Guide
    private lateinit var log: ScrollView
    private lateinit var logBar: LinearLayout
    private lateinit var gpu: CheckBox
    private lateinit var logText: TextView

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        session = Session.get(this)

        screen = Screen(this)
        title = TextView(this).apply {
            textSize = 24f
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            setTextColor(Color.WHITE)
        }
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000 }
        hint = TextView(this).apply { setTextColor(Color.LTGRAY) }
        download = Button(this).apply {
            setOnClickListener { session.download() }
        }
        pick = Button(this).apply {
            setText(R.string.pick)
            setOnClickListener { pick() }
        }
        retry = Button(this).apply {
            setText(R.string.retry)
            setOnClickListener {
                if (session.state is Session.State.Choose && !session.windows.lacksPack()) session.skipImageUpdate()
                else session.start()
            }
        }
        other = Button(this).apply {
            setText(R.string.other_pack)
            setOnClickListener { session.choose() }
        }
        guide = Guide(this, session.windows.limit, start = { session.start() }, despite = { session.startDespite() })
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(24), dp(24), dp(24), dp(24))
            addView(title)
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
            addView(hint, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(16) })
            for (b in listOf(download, pick, retry, other)) addView(b, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(16) })
        }
        logText = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 9f
            setTextColor(Color.GREEN)
            setTextIsSelectable(true)
        }
        log = ScrollView(this).apply {
            setBackgroundColor(0xE0000000.toInt())
            setPadding(dp(8), dp(48), dp(8), dp(8))
            addView(logText)
            visibility = View.GONE
        }
        val logButton = TextView(this).apply {
            setText(R.string.log)
            setTextColor(Color.WHITE)
            setBackgroundColor(0x60808080)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { toggleLog() }
        }
        logBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(64), 0)
            // The text is renewed every second, which ends a selection.
            addView(Button(this@MainActivity).apply {
                setText(R.string.copy)
                isAllCaps = false
                setOnClickListener { copyLog() }
            })
            gpu = CheckBox(this@MainActivity).apply {
                setText(R.string.gpu)
                setTextColor(Color.WHITE)
                isChecked = session.windows.gpu
                setOnCheckedChangeListener { _, on -> session.windows.gpu = on }
            }
            addView(gpu)
            visibility = View.GONE
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(screen, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER))
            addView(panel, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(guide, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(log, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(logBar, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START))
            addView(logButton, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END))
        })
        window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }

        screen.onSeen = session::seen
        screen.onTouch = { ms, fingers -> session.link?.touch(ms, fingers) }
        session.onNewFrame = screen::show
        session.frame?.let { screen.show(it) }
        session.onState = ::show
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        session.onSoundHint = { h ->
            val text = when (h) {
                Sound.Hint.ANDROID_IS_SILENT -> R.string.sound_android_is_silent
                Sound.Hint.ANOTHER_APP_PLAYS -> R.string.sound_another_app_plays
                Sound.Hint.NO_STREAM -> R.string.sound_no_stream
            }
            runOnUiThread { Toast.makeText(this, text, Toast.LENGTH_LONG).show() }
        }
        session.camera.onAsk = ::askForCamera
        session.wifi.onAsk = ::askForNames
        show(session.state)

        // For apps that target 36 Android 16 calls nothing else.
        if (Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, ::back)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private var resumed = false

    override fun onPause() {
        super.onPause()
        resumed = false
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        guide.look()
        askForCamera()
        askForNames()
    }

    /** A question for a permission is on the screen: the camera's, or that for the names of Wi-Fi networks. */
    private var asks = false

    /** A Windows program wants the camera for the first time. If nobody sees the app then, the question comes when it is seen again. */
    private var askedAt = 0L
    private var blocked: AlertDialog? = null

    private fun askForCamera() {
        if (!session.camera.asking || asks || !resumed) return
        asks = true
        askedAt = SystemClock.uptimeMillis()
        requestPermissions(arrayOf(Manifest.permission.CAMERA), CAMERA)
    }

    /** The user looks at the Wi-Fi networks in Windows. Android asks for the location then, so it is said first what for. */
    private fun askForNames() {
        if (!session.wifi.asking || asks || !resumed) return
        asks = true
        AlertDialog.Builder(this)
            .setTitle(R.string.wifi_title)
            .setMessage(R.string.wifi_why)
            .setPositiveButton(R.string.wifi_go_on) { _, _ ->
                askedAt = SystemClock.uptimeMillis()
                requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), NAMES)
            }
            .setNegativeButton(R.string.wifi_no) { _, _ -> named(false) }
            .setOnCancelListener { named(false) }
            .show()
    }

    private fun named(yes: Boolean) {
        asks = false
        session.wifi.answered(yes)
        askForCamera()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        when (code) {
            CAMERA -> {
                asks = false
                // Without a result Android has not shown the question, as another one was there.
                if (results.isEmpty()) return
                val yes = results[0] == PackageManager.PERMISSION_GRANTED
                session.camera.answered(yes)
                if (!yes && unasked(Manifest.permission.CAMERA)) onlySettingsHelp(R.string.camera_blocked, R.string.camera_blocked_how)
                askForNames()
            }
            // The user may allow the rough location only; that gives no names.
            NAMES -> {
                if (results.isEmpty()) {
                    asks = false
                    return
                }
                val yes = results.getOrNull(permissions.indexOf(Manifest.permission.ACCESS_FINE_LOCATION)) == PackageManager.PERMISSION_GRANTED
                named(yes)
                if (!yes && unasked(Manifest.permission.ACCESS_FINE_LOCATION)) onlySettingsHelp(R.string.wifi_blocked, R.string.wifi_blocked_how)
            }
            else -> {
                askForCamera()
                askForNames()
            }
        }
    }

    /** After two refusals Android answers "no" by itself, at once and without a question. Then only its settings help. */
    private fun unasked(permission: String) = SystemClock.uptimeMillis() - askedAt < 400 && !shouldShowRequestPermissionRationale(permission)

    private fun onlySettingsHelp(title: Int, how: Int) {
        if (isFinishing || blocked?.isShowing == true) return
        blocked = AlertDialog.Builder(this).setTitle(title).setMessage(how)
            .setPositiveButton(R.string.camera_blocked_open) { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    /** Android has no type for a pack, so every file can be chosen. */
    private fun pick() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PACK)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "$e", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        super.onActivityResult(code, result, data)
        if (code == PACK) data?.data?.let(session::take)
    }

    override fun onDestroy() {
        super.onDestroy()
        session.onState = {}
        session.onSoundHint = {}
        session.camera.onAsk = {}
        session.wifi.onAsk = {}
        session.onNewFrame = { _, _ -> }
        screen.release()
    }

    private fun show(s: Session.State) {
        guide.show(s == Session.State.Limited)
        panel.visibility = if (s == Session.State.Running) View.GONE else View.VISIBLE
        bar.visibility = if (s is Session.State.Unpacking || s == Session.State.Starting || s == Session.State.Closing) View.VISIBLE else View.GONE
        bar.isIndeterminate = (s as? Session.State.Unpacking)?.done == null
        val stopped = s is Session.State.Failed || s == Session.State.Off
        val downloading = s is Session.State.Unpacking && s.work == Windows.Work.DOWNLOAD
        download.visibility = if (s is Session.State.Choose) View.VISIBLE else View.GONE
        if (s is Session.State.Choose) {
            val label = if (s.ask == Windows.Ask.UPDATE) R.string.download_update else R.string.download_image
            download.text = getString(label, session.windows.imageTag)
        }
        // Always keep the local import entry available on Choose AND while downloading from GitHub.
        pick.visibility = if (s is Session.State.Choose || downloading) View.VISIBLE else View.GONE
        retry.visibility = if (stopped || s is Session.State.Choose && !session.windows.lacksPack()) View.VISIBLE else View.GONE
        retry.setText(
            when {
                s is Session.State.Choose -> R.string.skip_update
                s is Session.State.Failed -> R.string.retry
                else -> R.string.turn_on
            },
        )
        // A newer one, or one in place of a damaged one. With the files in the app a newer app brings them.
        other.visibility = if (stopped && !session.windows.packed && session.windows.unfit() == null) View.VISIBLE else View.GONE
        if (s is Session.State.Unpacking) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        when (s) {
            is Session.State.Unpacking -> {
                title.text = getString(s.work.title) + (s.done?.let { String.format(Locale.ROOT, "  %.1f%%", it * 100) } ?: "")
                hint.text = listOfNotNull(s.detail, getString(s.work.hint)).joinToString("\n\n")
                bar.progress = ((s.done ?: 0f) * 1000).toInt()
            }
            Session.State.Starting -> {
                title.setText(R.string.starting)
                hint.text = ""
            }
            Session.State.Closing -> {
                title.setText(R.string.closing)
                hint.setText(R.string.closing_hint)
            }
            is Session.State.Choose -> {
                title.setText(s.ask.title)
                hint.text = listOfNotNull(s.wrong, getString(s.ask.text, session.windows.imageTag)).joinToString("\n\n")
            }
            is Session.State.Failed -> {
                title.setText(R.string.failed)
                hint.text = s.why
            }
            Session.State.Off, Session.State.Limited, Session.State.Running -> {
                title.text = if (s == Session.State.Off) getString(R.string.off) else ""
                hint.text = ""
            }
        }
    }

    private fun toggleLog() {
        val on = log.visibility != View.VISIBLE
        log.visibility = if (on) View.VISIBLE else View.GONE
        logBar.visibility = log.visibility
        gpu.visibility = if (session.windows.gpuDriver()) View.VISIBLE else View.GONE
        if (on) refreshLog()
    }

    /** The end of the log of what is going on: the unpacker's or the kernel's. */
    private fun logEnd(bytes: Int): String {
        val w = session.windows
        return (if (session.state is Session.State.Unpacking) null else Windows.tail(w.kernelLog, bytes).ifEmpty { null }) ?: Windows.tail(w.unpackLog, bytes)
    }

    private fun copyLog() {
        // Android passes at most 1 MB, two bytes a letter.
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.log), logEnd(200_000)))
        // Android 13 and later show by themselves that something was copied.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, R.string.copied, Toast.LENGTH_SHORT).show()
    }

    private fun refreshLog() {
        if (log.visibility != View.VISIBLE || isDestroyed) return
        val text = logEnd(20000)
        if (text != logText.text.toString()) {
            logText.text = text
            log.post { log.fullScroll(View.FOCUS_DOWN) }
        }
        log.postDelayed(::refreshLog, 1000)
    }

    /** Keys of a keyboard. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val volume = when (e.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> 0xAF
            KeyEvent.KEYCODE_VOLUME_DOWN -> 0xAE
            KeyEvent.KEYCODE_VOLUME_MUTE -> 0xAD
            else -> 0
        }
        if (volume != 0) {
            val windows = session.state == Session.State.Running && log.visibility != View.VISIBLE
            return windows && session.volume(volume, e.action == KeyEvent.ACTION_DOWN) || super.dispatchKeyEvent(e)
        }
        val code = when (e.keyCode) {
            KeyEvent.KEYCODE_ENTER -> 0x0D
            KeyEvent.KEYCODE_DEL -> 0x08
            KeyEvent.KEYCODE_TAB -> 0x09
            KeyEvent.KEYCODE_SPACE -> 0x20
            KeyEvent.KEYCODE_ESCAPE -> 0x1B
            KeyEvent.KEYCODE_META_LEFT -> 0x5B
            KeyEvent.KEYCODE_DPAD_LEFT -> 0x25
            KeyEvent.KEYCODE_DPAD_UP -> 0x26
            KeyEvent.KEYCODE_DPAD_RIGHT -> 0x27
            KeyEvent.KEYCODE_DPAD_DOWN -> 0x28
            KeyEvent.KEYCODE_NUMPAD_ENTER -> 0x0D
            KeyEvent.KEYCODE_FORWARD_DEL -> 0x2E
            KeyEvent.KEYCODE_MOVE_HOME -> 0x24
            KeyEvent.KEYCODE_MOVE_END -> 0x23
            KeyEvent.KEYCODE_PAGE_UP -> 0x21
            KeyEvent.KEYCODE_PAGE_DOWN -> 0x22
            KeyEvent.KEYCODE_CAPS_LOCK -> 0x14
            KeyEvent.KEYCODE_SHIFT_LEFT -> 0xA0
            KeyEvent.KEYCODE_SHIFT_RIGHT -> 0xA1
            KeyEvent.KEYCODE_CTRL_LEFT -> 0xA2
            KeyEvent.KEYCODE_CTRL_RIGHT -> 0xA3
            KeyEvent.KEYCODE_ALT_LEFT -> 0xA4
            KeyEvent.KEYCODE_ALT_RIGHT -> 0xA5
            KeyEvent.KEYCODE_SEMICOLON -> 0xBA
            KeyEvent.KEYCODE_EQUALS -> 0xBB
            KeyEvent.KEYCODE_COMMA -> 0xBC
            KeyEvent.KEYCODE_MINUS -> 0xBD
            KeyEvent.KEYCODE_PERIOD -> 0xBE
            KeyEvent.KEYCODE_SLASH -> 0xBF
            KeyEvent.KEYCODE_GRAVE -> 0xC0
            KeyEvent.KEYCODE_LEFT_BRACKET -> 0xDB
            KeyEvent.KEYCODE_BACKSLASH -> 0xDC
            KeyEvent.KEYCODE_RIGHT_BRACKET -> 0xDD
            KeyEvent.KEYCODE_APOSTROPHE -> 0xDE
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> 0x30 + e.keyCode - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 0x41 + e.keyCode - KeyEvent.KEYCODE_A
            else -> return super.dispatchKeyEvent(e)
        }
        val link = session.link
        if (link == null || session.state != Session.State.Running || log.visibility == View.VISIBLE) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_DOWN || e.action == KeyEvent.ACTION_UP) link.key(code, e.action == KeyEvent.ACTION_DOWN)
        return true
    }

    /** Android's Back is Windows' Back button too. */
    private fun back() {
        val link = session.link
        if (log.visibility == View.VISIBLE) {
            toggleLog()
        } else if (link != null && session.state == Session.State.Running) {
            link.key(0xA6, true) // VK_BROWSER_BACK
            link.key(0xA6, false)
        } else {
            moveTaskToBack(true)
        }
    }

    @Deprecated("Only called before Android 13")
    override fun onBackPressed() = back()

    private companion object {
        /** The number of the question for the camera; 1 is the one for notifications. */
        const val CAMERA = 2

        /** The one for the names of Wi-Fi networks. */
        const val NAMES = 3

        /** The one for a file. */
        const val PACK = 4
    }
}
