package run.w10m.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsetsController
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.TextView

/** The look of the app's own pages, the same on every phone. The colours are in res/values/colors.xml, those by night in values-night. */
class Look(private val context: Context) {
    enum class Kind(val back: Int, val front: Int) {
        MAIN(R.color.accent, R.color.on_accent),
        TONAL(R.color.tonal, R.color.on_tonal),
        BAD(R.color.bad_soft, R.color.bad),
        GOOD(R.color.good_soft, R.color.good),
        WARN(R.color.warn_soft, R.color.warn),
        PLAIN(android.R.color.transparent, R.color.on_tonal),
    }

    fun dp(n: Int) = (n * context.resources.displayMetrics.density).toInt()

    fun color(id: Int) = context.getColor(id)

    fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    /** From one colour to another, from above to below or, with [across], also from left to right. */
    fun gradient(from: Int, to: Int, radius: Int = 0, across: Boolean = false) = GradientDrawable(
        if (across) GradientDrawable.Orientation.TL_BR else GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(color(from), color(to)),
    ).apply { cornerRadius = dp(radius).toFloat() }

    fun page() = gradient(R.color.page_top, R.color.page_bottom)

    /** What a finger leaves on something that can be tapped. */
    fun ripple(under: Drawable?, radius: Int) =
        RippleDrawable(ColorStateList.valueOf(color(R.color.text_soft) and 0xFFFFFF or 0x2E000000), under, shape(Color.WHITE, radius))

    fun text(size: Float, color: Int = R.color.text, medium: Boolean = false) = TextView(context).apply {
        textSize = size
        setTextColor(color(color))
        if (medium) typeface = MEDIUM
    }

    fun icon(what: Int, color: Int) = ImageView(context).apply {
        setImageResource(what)
        imageTintList = ColorStateList.valueOf(color(color))
    }

    /** A picture that can be tapped, 44 dp large. [says]: for those who hear the screen. */
    fun iconButton(what: Int, says: Int, tap: () -> Unit) = icon(what, R.color.text).apply {
        contentDescription = context.getString(says)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = ripple(null, 22)
        setOnClickListener { tap() }
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
    }

    /** [small]: beside a text, rather than on a line of its own. */
    fun button(kind: Kind, small: Boolean = false): Button = Button(context, null, 0, 0).apply {
        isFocusable = true
        isAllCaps = false
        gravity = Gravity.CENTER
        typeface = MEDIUM
        textSize = if (small) 14f else 15.5f
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        minHeight = dp(if (small) 36 else 50)
        if (small) setPadding(dp(16), dp(6), dp(16), dp(6)) else setPadding(dp(20), dp(10), dp(20), dp(10))
        dress(this, kind)
    }

    fun dress(button: Button, kind: Kind) = button.apply {
        setTextColor(color(kind.front))
        background = ripple(shape(color(kind.back), 25), 25)
    }

    /** One that cannot be tapped now looks so. */
    fun enable(button: View, yes: Boolean) {
        button.isEnabled = yes
        button.alpha = if (yes) 1f else 0.45f
    }

    /** A word or two about how something is. */
    fun chip() = text(12f, medium = true).apply { setPadding(dp(10), dp(4), dp(10), dp(4)) }

    fun chip(chip: TextView, kind: Kind, says: Int) = chip.apply {
        setText(says)
        setTextColor(color(kind.front))
        background = shape(color(kind.back), 12)
        visibility = View.VISIBLE
    }

    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    fun row() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun card() = column().apply {
        background = shape(color(R.color.card), CARD)
        clipToOutline = true
    }

    /** A thin line of progress. */
    fun bar() = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        progressTintList = ColorStateList.valueOf(color(R.color.accent))
        indeterminateTintList = progressTintList
        progressBackgroundTintList = ColorStateList.valueOf(color(R.color.track))
    }

    fun switch() = Switch(context).apply {
        fun states(on: Drawable, off: Drawable) = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), on)
            addState(intArrayOf(), off)
        }
        fun track(color: Int) = shape(color(color), 14).apply { setSize(dp(48), dp(28)) }
        showText = false
        switchMinWidth = dp(48)
        trackTintList = null
        thumbTintList = null
        trackDrawable = states(track(R.color.accent), track(R.color.track))
        // The edge that cannot be seen keeps it 4 dp inside of the track. An inset would be taken for padding, which the switch adds.
        thumbDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
            setStroke(dp(8), Color.TRANSPARENT)
            setSize(dp(28), dp(28))
        }
        background = null
    }

    /** A row with a switch at its end. All of it can be tapped, and it is one thing for those who hear the screen. */
    fun switchRow(icon: Int, title: Int, about: Int, on: Boolean, turned: (Boolean) -> Unit): Pair<LinearLayout, Switch> {
        val switch = switch().apply {
            isChecked = on
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnCheckedChangeListener { _, yes -> turned(yes) }
        }
        val (row, _) = entry(icon, title, context.getString(about), switch) { switch.toggle() }
        row.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Switch::class.java.name
                info.isCheckable = true
                @Suppress("DEPRECATION")
                info.isChecked = switch.isChecked
            }
        }
        return row to switch
    }

    /** A row of a card: a picture, what it is, something about it, and [end]. Gives the row and the view of [about]. */
    fun entry(icon: Int, title: Int, about: String, end: View?, tap: (() -> Unit)?): Pair<LinearLayout, TextView> {
        val more = text(13f, R.color.text_soft).apply { text = about }
        val row = row().apply {
            minimumHeight = dp(64)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            addView(icon(icon, R.color.on_tonal).apply {
                background = shape(color(R.color.tonal), 12)
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }, LinearLayout.LayoutParams(dp(38), dp(38)))
            addView(column().apply {
                addView(text(15.5f, medium = true).apply { setText(title) })
                addView(more, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(2) })
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
            if (end != null) addView(end, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(12) })
            if (tap != null) {
                background = ripple(null, 0)
                setOnClickListener { tap() }
            }
        }
        return row to more
    }

    companion object {
        /** The corners of a card, in dp. */
        const val CARD = 22
        val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

        fun night(c: Configuration) = c.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

        /** The page goes on under Android's bars, on every version alike: dark signs over a light page, and the other way round. */
        fun bars(activity: Activity) {
            activity.window.setDecorFitsSystemWindows(false)
            // Nothing that can be read is under the bar at the bottom: no veil there.
            activity.window.isNavigationBarContrastEnforced = false
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            activity.window.insetsController?.setSystemBarsAppearance(if (night(activity.resources.configuration)) 0 else light, light)
        }
    }
}

/** How far something is, as a ring that fills. [done] null: nobody can say, and a part of it goes round. */
@SuppressLint("ViewConstructor")
class Ring(context: Context, private val look: Look) : View(context) {
    enum class Shows { NOTHING, PROGRESS }

    private val wide = look.dp(10).toFloat()
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = look.color(R.color.card) }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = wide
        color = look.color(R.color.track)
    }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = wide
        strokeCap = Paint.Cap.ROUND
    }
    private var shader: SweepGradient? = null
    private val turn = Matrix()

    private var shows = Shows.NOTHING
    private var done: Float? = null
    /** What is drawn of [done]: it follows, as the numbers come in steps. */
    private var drawn = 0f
    private var follow: ValueAnimator? = null
    private val round = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 1400
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { invalidate() }
    }

    fun show(shows: Shows, done: Float? = null) {
        val from = if (this.shows == shows && this.done != null) drawn else 0f
        if (this.shows == shows && this.done == done) return
        this.shows = shows
        this.done = done
        follow?.cancel()
        if (done != null) follow = ValueAnimator.ofFloat(from, done).apply {
            duration = 350
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                drawn = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        spin()
        invalidate()
    }

    private fun spin() {
        val yes = shows == Shows.PROGRESS && done == null && isShown && isAttachedToWindow
        if (yes && !round.isStarted) round.start() else if (!yes && round.isStarted) round.cancel()
    }

    override fun onVisibilityAggregated(visible: Boolean) {
        super.onVisibilityAggregated(visible)
        spin()
    }

    override fun onDetachedFromWindow() {
        round.cancel()
        follow?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        val (from, to) = look.color(R.color.accent) to look.color(R.color.accent_mint)
        shader = SweepGradient(w / 2f, h / 2f, intArrayOf(from, to, from), null)
        arc.shader = shader
    }

    override fun onDraw(canvas: Canvas) {
        val (x, y) = width / 2f to height / 2f
        val r = minOf(x, y) - wide / 2
        canvas.drawCircle(x, y, r, disc)
        canvas.drawCircle(x, y, r, track)
        if (shows != Shows.PROGRESS) return
        val spins = done == null
        val start = -90f + if (spins) round.animatedValue as Float else 0f
        turn.setRotate(start, x, y)
        shader?.setLocalMatrix(turn)
        val sweep = if (spins) 90f else 360f * drawn
        if (sweep > 0.5f) canvas.drawArc(x - r, y - r, x + r, y + r, start, sweep, false, arc)
    }
}
