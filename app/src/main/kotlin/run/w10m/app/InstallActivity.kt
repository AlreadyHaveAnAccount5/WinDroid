package run.w10m.app

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * Universal Windows App Installer & Android Share-to-Windows entry point.
 *
 * Handles:
 * - Direct launch from Settings / File Transfer ("Install Windows App")
 * - Android `ACTION_VIEW` on `.appx`, `.appxbundle`, `.msix`, `.msixbundle`, `.xap`, `.cer`
 * - Android `ACTION_SEND` / `ACTION_SEND_MULTIPLE` for app packages OR regular files (quick copy into Windows!)
 */
class InstallActivity : Activity() {
    private lateinit var session: Session
    private val main = Handler(Looper.getMainLooper())

    private var selectedFile: File? = null
    private var selectedInfo: AppInstaller.PackageInfo? = null
    private val extraDeps = mutableListOf<File>()
    private var extraCert: File? = null
    private var activeJobId: String? = null
    private var pollActive = false

    // Shared non-app files mode
    private var sharedUris: List<Uri> = emptyList()
    private var selectedTargetFolder = "Downloads"

    // Views
    private lateinit var headerTitle: TextView
    private lateinit var contentHost: LinearLayout

    // App installer mode views
    private lateinit var pkgTitleView: TextView
    private lateinit var pkgMetaView: TextView
    private lateinit var pkgWarnView: TextView
    private lateinit var extrasView: TextView
    private lateinit var modeGroup: RadioGroup
    private lateinit var modeAutoRadio: RadioButton
    private lateinit var modeLooseRadio: RadioButton
    private lateinit var installBtn: Button
    private lateinit var openWindowsBtn: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var statusView: TextView

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        session = Session.get(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG_DARK)
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val sys = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom)
            insets
        }
        root.addView(buildHeader())
        contentHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(28))
        }
        root.addView(ScrollView(this).apply { addView(contentHost) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)

        handleIncomingIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        pollActive = false
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun buildHeader(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(CARD_BG)
            setPadding(dp(8), dp(10), dp(12), dp(10))
        }
        val backBtn = TextView(this).apply {
            text = "←"
            textSize = 22f
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(4), dp(16), dp(4))
            setOnClickListener { finish() }
        }
        headerTitle = TextView(this).apply {
            setText(R.string.installer_title)
            textSize = 19f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
        }
        bar.addView(backBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        bar.addView(headerTitle, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        return bar
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(CARD_BG)
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), CARD_STROKE)
        }
        setPadding(dp(16), dp(14), dp(16), dp(14))
    }

    private fun handleIncomingIntent(intent: Intent?) {
        contentHost.removeAllViews()
        pollActive = false
        activeJobId = null
        extraDeps.clear()
        extraCert = null

        val localPath = intent?.getStringExtra(EXTRA_LOCAL_FILE)
        if (!localPath.isNullOrBlank()) {
            buildInstallerUi()
            val f = File(localPath)
            if (f.isFile) loadPackageFile(f) else showStatus(getString(R.string.installer_file_missing), isError = true)
            return
        }

        val action = intent?.action
        when (action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data
                buildInstallerUi()
                if (uri != null) importUriForInstall(uri)
            }
            Intent.ACTION_SEND -> {
                val uri = extractStreamUri(intent)
                if (uri != null) {
                    val name = WindowsFiles.displayName(this, uri)
                    if (WindowsFiles.isWindowsAppFile(name)) {
                        buildInstallerUi()
                        importUriForInstall(uri)
                    } else {
                        sharedUris = listOf(uri)
                        buildQuickSendUi(showInstallButton = WindowsFiles.isInstallableCandidate(name))
                    }
                } else {
                    buildInstallerUi()
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = extractMultipleStreamUris(intent)
                if (uris.size == 1 && WindowsFiles.isWindowsAppFile(WindowsFiles.displayName(this, uris[0]))) {
                    buildInstallerUi()
                    importUriForInstall(uris[0])
                } else if (uris.isNotEmpty()) {
                    sharedUris = uris
                    buildQuickSendUi(showInstallButton = false)
                } else {
                    buildInstallerUi()
                }
            }
            else -> buildInstallerUi()
        }
    }

    @Suppress("DEPRECATION")
    private fun extractStreamUri(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun extractMultipleStreamUris(intent: Intent): List<Uri> =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()

    // ── Mode A: Universal Windows App Installer ──────────────────────────────

    private fun buildInstallerUi() {
        headerTitle.setText(R.string.installer_title)
        contentHost.removeAllViews()

        val intro = TextView(this).apply {
            setText(R.string.installer_subtitle)
            textSize = 13f
            setTextColor(TEXT_SECONDARY)
            setPadding(dp(2), 0, dp(2), dp(12))
        }
        contentHost.addView(intro)

        // Package info card
        val pkgCard = card()
        pkgTitleView = TextView(this).apply {
            setText(R.string.installer_no_package)
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
        }
        pkgMetaView = TextView(this).apply {
            textSize = 13f
            setTextColor(TEXT_PRIMARY)
            setPadding(0, dp(6), 0, 0)
        }
        pkgWarnView = TextView(this).apply {
            textSize = 12f
            setTextColor(WARN)
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }
        extrasView = TextView(this).apply {
            textSize = 12f
            setTextColor(ACCENT)
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }

        val pickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        val pickBtn = Button(this).apply {
            isAllCaps = false
            setText(R.string.installer_pick_package)
            setOnClickListener { pickFile(REQ_PICK_PKG, multiple = false) }
        }
        val addDepBtn = Button(this).apply {
            isAllCaps = false
            setText(R.string.installer_add_dep)
            setOnClickListener { pickFile(REQ_PICK_DEP, multiple = true) }
        }
        val addCertBtn = Button(this).apply {
            isAllCaps = false
            setText(R.string.installer_add_cert)
            setOnClickListener { pickFile(REQ_PICK_CERT, multiple = false) }
        }
        pickRow.addView(pickBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        pickRow.addView(addDepBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        pickRow.addView(addCertBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })

        pkgCard.addView(pkgTitleView)
        pkgCard.addView(pkgMetaView)
        pkgCard.addView(pkgWarnView)
        pkgCard.addView(extrasView)
        pkgCard.addView(pickRow)
        contentHost.addView(pkgCard)

        // Install mode card
        val modeCard = card()
        val modeLabel = TextView(this).apply {
            setText(R.string.installer_mode_label)
            textSize = 14f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(6))
        }
        modeGroup = RadioGroup(this)
        modeAutoRadio = RadioButton(this).apply {
            id = View.generateViewId()
            setText(R.string.installer_mode_auto)
            setTextColor(TEXT_PRIMARY)
            textSize = 13f
            isChecked = true
        }
        modeLooseRadio = RadioButton(this).apply {
            id = View.generateViewId()
            setText(R.string.installer_mode_loose)
            setTextColor(TEXT_PRIMARY)
            textSize = 13f
        }
        modeGroup.addView(modeAutoRadio)
        modeGroup.addView(modeLooseRadio)
        modeCard.addView(modeLabel)
        modeCard.addView(modeGroup)
        contentHost.addView(modeCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })

        // Action & live progress card
        val actCard = card()
        installBtn = Button(this).apply {
            isAllCaps = false
            isEnabled = false
            setText(R.string.installer_install_now)
            setOnClickListener { startInstall() }
        }
        openWindowsBtn = Button(this).apply {
            isAllCaps = false
            visibility = View.GONE
            setText(R.string.installer_open_windows)
            setOnClickListener { openWindows() }
        }
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(installBtn)
            addView(openWindowsBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(10) })
        }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        statusView = TextView(this).apply {
            textSize = 13f
            setTextColor(TEXT_SECONDARY)
            setPadding(0, dp(8), 0, 0)
            setText(
                if (session.state == Session.State.Running) R.string.installer_windows_running
                else R.string.installer_windows_off_hint,
            )
        }
        actCard.addView(btnRow)
        actCard.addView(progressBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        actCard.addView(statusView)
        contentHost.addView(actCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
    }

    private fun pickFile(requestCode: Int, multiple: Boolean) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            if (multiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        runCatching { startActivityForResult(i, requestCode) }
            .onFailure { Toast.makeText(this, it.message ?: "$it", Toast.LENGTH_LONG).show() }
    }

    @Deprecated("Uses standard Activity result")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { uris += it }
        }
        if (uris.isEmpty()) data.data?.let { uris += it }
        if (uris.isEmpty()) return

        when (requestCode) {
            REQ_PICK_PKG -> importUriForInstall(uris.first())
            REQ_PICK_DEP -> importExtraFiles(uris, isCert = false)
            REQ_PICK_CERT -> importExtraFiles(listOf(uris.first()), isCert = true)
        }
    }

    private fun importUriForInstall(uri: Uri) {
        progressBar.visibility = View.VISIBLE
        installBtn.isEnabled = false
        showStatus(getString(R.string.installer_reading))
        Thread({
            try {
                val cacheDir = File(cacheDir, "install_pick").apply { mkdirs() }
                val copied = WindowsFiles.importUri(this, uri, cacheDir)
                main.post {
                    if (isDestroyed) return@post
                    progressBar.visibility = View.GONE
                    loadPackageFile(copied)
                }
            } catch (e: Exception) {
                main.post {
                    if (isDestroyed) return@post
                    progressBar.visibility = View.GONE
                    showStatus(e.message ?: "$e", isError = true)
                }
            }
        }, "inspect-pkg").start()
    }

    private fun importExtraFiles(uris: List<Uri>, isCert: Boolean) {
        Thread({
            try {
                val cacheDir = File(cacheDir, "install_extras").apply { mkdirs() }
                val imported = uris.map { WindowsFiles.importUri(this, it, cacheDir) }
                main.post {
                    if (isDestroyed) return@post
                    if (isCert) extraCert = imported.firstOrNull() else extraDeps += imported
                    renderExtras()
                }
            } catch (e: Exception) {
                main.post { Toast.makeText(this, e.message ?: "$e", Toast.LENGTH_LONG).show() }
            }
        }, "extra-pkg").start()
    }

    private fun loadPackageFile(file: File) {
        selectedFile = file
        val info = AppInstaller.inspect(file)
        selectedInfo = info
        pkgTitleView.text = "${info.displayName}  [${info.format.label}]"
        val lines = mutableListOf<String>()
        lines += "${getString(R.string.installer_file_label)}: ${file.name} (${Formatter.formatShortFileSize(this, file.length())})"
        if (info.version.isNotBlank()) lines += "${getString(R.string.installer_version_label)}: ${info.version}"
        if (info.architecture.isNotBlank()) lines += "${getString(R.string.installer_arch_label)}: ${info.architecture}"
        if (info.publisher.isNotBlank()) lines += "${getString(R.string.installer_publisher_label)}: ${info.publisher}"
        val sigText = if (info.isSigned) getString(R.string.installer_signed_yes) else getString(R.string.installer_signed_no)
        if (info.format != AppInstaller.Format.CERT && info.format != AppInstaller.Format.XAP) {
            lines += "${getString(R.string.installer_signature_label)}: $sigText"
        }
        if (info.dependencies.isNotEmpty()) {
            lines += "${getString(R.string.installer_deps_label)}: ${info.dependencies.joinToString(", ")}"
        }
        if (info.bundledDepsCount > 0) {
            lines += getString(R.string.installer_bundled_deps, info.bundledDepsCount)
        }
        if (info.sidecarCertName != null && info.format == AppInstaller.Format.ZIP) {
            lines += getString(R.string.installer_sidecar_cert, info.sidecarCertName)
        }
        pkgMetaView.text = lines.joinToString("\n")
        if (info.warnings.isNotEmpty()) {
            pkgWarnView.text = info.warnings.joinToString("\n") { "• $it" }
            pkgWarnView.visibility = View.VISIBLE
        } else {
            pkgWarnView.visibility = View.GONE
        }
        renderExtras()
        installBtn.isEnabled = info.format != AppInstaller.Format.UNKNOWN
        installBtn.setText(
            if (session.state == Session.State.Running) R.string.installer_install_now
            else R.string.installer_start_and_install,
        )
    }

    private fun renderExtras() {
        val parts = mutableListOf<String>()
        if (extraDeps.isNotEmpty()) parts += getString(R.string.installer_extra_deps_count, extraDeps.size)
        extraCert?.let { parts += getString(R.string.installer_extra_cert_name, it.name) }
        extrasView.text = parts.joinToString(" · ")
        extrasView.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun startInstall() {
        val file = selectedFile ?: return
        if (WindowsFiles.driveRoot(this) == null) {
            showStatus(getString(R.string.installer_drive_not_ready), isError = true)
            return
        }
        val mode = if (modeLooseRadio.isChecked) AppInstaller.Mode.LOOSE_DEV else AppInstaller.Mode.AUTO
        installBtn.isEnabled = false
        progressBar.visibility = View.VISIBLE
        showStatus(getString(R.string.installer_preparing))

        val depsCopy = extraDeps.toList()
        val certCopy = extraCert
        Thread({
            try {
                val jobId = AppInstaller.prepareAndQueue(this, file, mode, depsCopy, certCopy)
                main.post {
                    if (isDestroyed) return@post
                    activeJobId = jobId
                    if (session.state != Session.State.Running) {
                        session.start()
                        openWindowsBtn.visibility = View.VISIBLE
                        showStatus(getString(R.string.installer_queued_starting))
                    } else {
                        showStatus(getString(R.string.installer_running))
                    }
                    startPolling(jobId)
                }
            } catch (e: Exception) {
                main.post {
                    if (isDestroyed) return@post
                    progressBar.visibility = View.GONE
                    installBtn.isEnabled = true
                    showStatus(e.message ?: "$e", isError = true)
                }
            }
        }, "queue-install").start()
    }

    private fun startPolling(jobId: String) {
        pollActive = true
        val runnable = object : Runnable {
            override fun run() {
                if (!pollActive || isDestroyed || activeJobId != jobId) return
                val st = AppInstaller.readStatus(this@InstallActivity, jobId)
                if (st != null) {
                    if (st.isSuccess) {
                        pollActive = false
                        progressBar.visibility = View.GONE
                        installBtn.isEnabled = true
                        openWindowsBtn.visibility = View.VISIBLE
                        val methodTag = if (st.method.isNotBlank()) " (${st.method})" else ""
                        showStatus(getString(R.string.installer_done) + methodTag, isSuccess = true)
                        return
                    }
                    if (st.state == "error") {
                        pollActive = false
                        progressBar.visibility = View.GONE
                        installBtn.isEnabled = true
                        showStatus(AppInstaller.explainError(this@InstallActivity, st), isError = true)
                        return
                    }
                    showStatus("${st.step}: ${st.message}")
                }
                main.postDelayed(this, 800L)
            }
        }
        main.postDelayed(runnable, 500L)
    }

    private fun showStatus(text: String, isError: Boolean = false, isSuccess: Boolean = false) {
        statusView.text = text
        statusView.setTextColor(
            when {
                isError -> DANGER
                isSuccess -> SUCCESS
                else -> TEXT_PRIMARY
            },
        )
    }

    // ── Mode B: Quick Send-to-Windows for Shared Android Files ───────────────

    private fun buildQuickSendUi(showInstallButton: Boolean) {
        headerTitle.setText(R.string.send_to_windows_title)
        contentHost.removeAllViews()

        val c = card()
        val names = sharedUris.map { WindowsFiles.displayName(this, it) }
        val totalBytes = sharedUris.sumOf { WindowsFiles.fileSize(this, it).coerceAtLeast(0L) }
        val summary = TextView(this).apply {
            text = getString(
                R.string.send_to_windows_summary,
                names.size,
                if (totalBytes > 0L) " (${Formatter.formatShortFileSize(this@InstallActivity, totalBytes)})" else "",
            ) + "\n\n" + names.take(8).joinToString("\n") { "• $it" } +
                if (names.size > 8) "\n• … (+${names.size - 8})" else ""
            textSize = 14f
            setTextColor(Color.WHITE)
        }
        c.addView(summary)

        val folderLabel = TextView(this).apply {
            setText(R.string.send_to_windows_dest)
            textSize = 13f
            setTextColor(TEXT_SECONDARY)
            setPadding(0, dp(14), 0, dp(6))
        }
        c.addView(folderLabel)

        val folderScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        val folderRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = mutableListOf<TextView>()
        fun styleChips() {
            chips.forEach { tv ->
                val active = tv.text.toString() == selectedTargetFolder
                tv.setTextColor(if (active) Color.WHITE else TEXT_SECONDARY)
                tv.background = GradientDrawable().apply {
                    setColor(if (active) ACCENT else 0xFF252525.toInt())
                    cornerRadius = dp(8).toFloat()
                }
            }
        }
        for (folder in WindowsFiles.PUBLIC_FOLDERS) {
            val tv = TextView(this).apply {
                text = folder
                textSize = 12f
                maxLines = 1
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener {
                    selectedTargetFolder = folder
                    styleChips()
                }
            }
            chips += tv
            folderRow.addView(tv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
        }
        styleChips()
        folderScroll.addView(folderRow)
        c.addView(folderScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val sendProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            visibility = View.GONE
        }
        val sendStatus = TextView(this).apply {
            textSize = 13f
            setTextColor(TEXT_SECONDARY)
            setPadding(0, dp(8), 0, 0)
        }
        val sendBtn = Button(this).apply {
            isAllCaps = false
            setText(R.string.send_to_windows_action)
        }
        sendBtn.setOnClickListener {
            val destDir = WindowsFiles.publicFolder(this, selectedTargetFolder)
            if (destDir == null) {
                sendStatus.setTextColor(DANGER)
                sendStatus.setText(R.string.installer_drive_not_ready)
                return@setOnClickListener
            }
            sendBtn.isEnabled = false
            sendProgress.visibility = View.VISIBLE
            sendStatus.setTextColor(TEXT_PRIMARY)
            sendStatus.setText(R.string.files_importing)
            Thread({
                try {
                    var count = 0
                    for (u in sharedUris) {
                        WindowsFiles.importUri(this, u, destDir)
                        count++
                    }
                    main.post {
                        if (isDestroyed) return@post
                        sendProgress.visibility = View.GONE
                        sendStatus.setTextColor(SUCCESS)
                        sendStatus.text = getString(R.string.files_imported_to, count, selectedTargetFolder)
                        Toast.makeText(this, sendStatus.text, Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    main.post {
                        if (isDestroyed) return@post
                        sendProgress.visibility = View.GONE
                        sendBtn.isEnabled = true
                        sendStatus.setTextColor(DANGER)
                        sendStatus.text = e.message ?: "$e"
                    }
                }
            }, "send-to-win").start()
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14), 0, 0)
            addView(sendBtn)
        }
        if (showInstallButton && sharedUris.size == 1) {
            val asAppBtn = Button(this).apply {
                isAllCaps = false
                setText(R.string.installer_install_as_app)
                setOnClickListener {
                    val u = sharedUris.first()
                    buildInstallerUi()
                    importUriForInstall(u)
                }
            }
            btnRow.addView(asAppBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })
        }
        val openFilesBtn = Button(this).apply {
            isAllCaps = false
            setText(R.string.files_title)
            setOnClickListener {
                startActivity(Intent(this@InstallActivity, FilesActivity::class.java))
                finish()
            }
        }
        btnRow.addView(openFilesBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(8) })

        c.addView(btnRow)
        c.addView(sendProgress, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        c.addView(sendStatus)
        contentHost.addView(c)
    }

    private fun openWindows() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
        finish()
    }

    companion object {
        const val EXTRA_LOCAL_FILE = "local_file"
        private const val REQ_PICK_PKG = 101
        private const val REQ_PICK_DEP = 102
        private const val REQ_PICK_CERT = 103

        private const val BG_DARK = 0xFF000000.toInt()
        private const val CARD_BG = 0xFF181818.toInt()
        private const val CARD_STROKE = 0xFF2C2C2C.toInt()
        private const val ACCENT = 0xFF0078D7.toInt()
        private const val SUCCESS = 0xFF4ADE80.toInt()
        private const val WARN = 0xFFFBBF24.toInt()
        private const val DANGER = 0xFFFF5C5C.toInt()
        private const val TEXT_PRIMARY = 0xFFE5E5E5.toInt()
        private const val TEXT_SECONDARY = 0xFF9E9E9E.toInt()
    }
}
