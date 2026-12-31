package com.mehedi.fndrcam.editor.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.snackbar.Snackbar
import com.mehedi.fndrcam.R

/**
 * Sheets and dialogs in the strict matte monochromatic system: solid charcoal
 * (#141414) surface, thin border, white active pill, grey secondary. No
 * translucency or blur; the scrim behind a sheet is the platform dim only.
 */
object Sheets {

    fun dialog(activity: Activity, content: View): BottomSheetDialog {
        val d = BottomSheetDialog(activity)
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = MatteDrawable(activity, MatteDrawable.SHEET)
            val p = MatteTokens.dp(activity, 16f).toInt()
            setPadding(p, MatteTokens.dp(activity, 12f).toInt(), p, MatteTokens.dp(activity, 28f).toInt())
            val handle = View(activity).apply {
                background = MatteDrawable(activity, MatteDrawable.PILL).apply { pressedFill = true }
            }
            addView(handle, LinearLayout.LayoutParams(MatteTokens.dp(activity, 36f).toInt(), MatteTokens.dp(activity, 4f).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = MatteTokens.dp(activity, 16f).toInt()
            })
            addView(content)
        }
        // long sheets scroll instead of being cut off at the bottom of the screen
        val scroller = androidx.core.widget.NestedScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            addView(wrap)
        }
        d.setContentView(scroller)
        // open fully: a half-open (peeking) sheet looked cropped
        d.behavior.skipCollapsed = true
        d.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        d.setOnShowListener {
            d.findViewById<View>(MaterialR.id.design_bottom_sheet)?.setBackgroundColor(Color.TRANSPARENT)
            d.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        }
        return d
    }

    fun title(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text
        textSize = MatteTokens.TYPE_TITLE
        typeface = MatteTokens.typefaceSemiBold(ctx)
        letterSpacing = MatteTokens.TRACK_TIGHT
        includeFontPadding = false
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
        setTextColor(MatteTokens.white(MatteTokens.CONTENT_ALPHA))
        setPadding(0, 0, 0, MatteTokens.dp(ctx, 8f).toInt())
    }

    fun body(ctx: Context, text: String, alpha: Float = MatteTokens.SECONDARY_ALPHA): TextView = TextView(ctx).apply {
        this.text = text
        textSize = MatteTokens.TYPE_BODY
        typeface = MatteTokens.typeface(ctx)
        letterSpacing = MatteTokens.TRACK_LABEL
        includeFontPadding = false
        setTextColor(MatteTokens.white(alpha))
        setLineSpacing(MatteTokens.dp(ctx, 4f), 1f)
    }

    fun pill(ctx: Context, icon: Int, text: String, onClick: () -> Unit): MattePill = MattePill(ctx).apply {
        set(icon, text, null)
        setOnClickListener { onClick() }
    }

    /** Thin separator line for lists inside sheets. */
    fun separator(ctx: Context): View = View(ctx).apply {
        setBackgroundColor(MatteTokens.separator)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, MatteTokens.dp(ctx, 1f).toInt())
    }

    /** Matte text input: solid charcoal rounded field, thin border, white text. */
    fun input(ctx: Context, hint: String, initial: String = ""): EditText = EditText(ctx).apply {
        this.hint = hint
        setText(initial)
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        textSize = MatteTokens.TYPE_BODY + 1
        typeface = MatteTokens.typeface(ctx)
        letterSpacing = MatteTokens.TRACK_LABEL
        includeFontPadding = false
        setTextColor(MatteTokens.white(MatteTokens.CONTENT_ALPHA))
        setHintTextColor(MatteTokens.white(MatteTokens.DISABLED_ALPHA))
        background = MatteDrawable(ctx, MatteDrawable.ROUNDED, 12f).apply { recessed = true }
        val px = MatteTokens.dp(ctx, 16f).toInt()
        setPadding(px, MatteTokens.dp(ctx, 12f).toInt(), px, MatteTokens.dp(ctx, 12f).toInt())
        backgroundTintList = null
    }

    /**
     * Matte replacement for a generic alert dialog: solid sheet, title, optional
     * message and/or input, optional item list, pill actions (positive = white).
     * Dismisses before running the chosen action, like AlertDialog.
     */
    fun alert(
        activity: Activity,
        title: String,
        message: String? = null,
        input: EditText? = null,
        items: List<String>? = null,
        onItem: ((Int) -> Unit)? = null,
        negative: String? = "Cancel",
        neutral: String? = null,
        onNeutral: (() -> Unit)? = null,
        positive: String? = null,
        onPositive: (() -> Unit)? = null
    ) {
        val ctx = activity
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(title(ctx, title))
        if (!message.isNullOrEmpty()) col.addView(body(ctx, message).apply {
            setPadding(0, 0, 0, MatteTokens.dp(ctx, 12f).toInt())
        })
        if (input != null) col.addView(input, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = MatteTokens.dp(ctx, 12f).toInt() })
        lateinit var d: BottomSheetDialog
        if (items != null) {
            for ((i, label) in items.withIndex()) {
                if (i > 0) col.addView(separator(ctx))
                col.addView(TextView(ctx).apply {
                    text = label
                    textSize = MatteTokens.TYPE_BODY + 1
                    typeface = MatteTokens.typefaceMedium(ctx)
                    letterSpacing = MatteTokens.TRACK_LABEL
                    includeFontPadding = false
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setTextColor(MatteTokens.white(MatteTokens.CONTENT_ALPHA))
                    gravity = Gravity.CENTER_VERTICAL
                    minHeight = MatteTokens.dp(ctx, 48f).toInt()
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { d.dismiss(); onItem?.invoke(i) }
                })
            }
        }
        val actions = listOfNotNull(
            neutral?.let { it to onNeutral },
            negative?.let { it to null },
            positive?.let { it to onPositive }
        )
        if (actions.isNotEmpty()) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, MatteTokens.dp(ctx, 16f).toInt(), 0, 0)
            }
            for ((i, pair) in actions.withIndex()) {
                if (i > 0) row.addView(View(ctx), LinearLayout.LayoutParams(MatteTokens.dp(ctx, 8f).toInt(), 1))
                val isPositive = pair.first == positive
                val b = pill(ctx, 0, pair.first) { d.dismiss(); pair.second?.invoke() }
                b.gravity = Gravity.CENTER
                (b as? MattePill)?.isPrimary = isPositive
                row.addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            col.addView(row)
        }
        d = dialog(activity, col)
        d.show()
    }

    /** Snackbar restyled to the matte system: solid charcoal pill, white text/action. */
    fun snackbar(host: View, text: String, long: Boolean = false, action: String? = null, onAction: (() -> Unit)? = null): Snackbar {
        val bar = Snackbar.make(host, text, if (long) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT)
        val ctx = host.context
        bar.view.background = MatteDrawable(ctx, MatteDrawable.PILL)
        bar.view.elevation = MatteTokens.dp(ctx, 4f)
        bar.setTextColor(MatteTokens.white(MatteTokens.CONTENT_ALPHA))
        bar.setActionTextColor(Color.WHITE)
        if (action != null) bar.setAction(action) { onAction?.invoke() }
        return bar
    }

    /** "Buy me a coffee": thank-you line, bKash number in large type, copy and close. No payment SDK. */
    fun coffee(activity: Activity) {
        val ctx = activity
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(title(ctx, ctx.getString(R.string.coffee_title)))
        col.addView(body(ctx, ctx.getString(R.string.coffee_thanks)))
        col.addView(TextView(ctx).apply {
            text = ctx.getString(R.string.coffee_via)
            textSize = MatteTokens.TYPE_CAPTION
            typeface = MatteTokens.typefaceSemiBold(ctx)
            letterSpacing = MatteTokens.TRACK_CAPS
            includeFontPadding = false
            setTextColor(MatteTokens.white(MatteTokens.SECONDARY_ALPHA))
            setPadding(0, MatteTokens.dp(ctx, 20f).toInt(), 0, MatteTokens.dp(ctx, 4f).toInt())
        })
        val number = ctx.getString(R.string.bkash_number)
        col.addView(TextView(ctx).apply {
            text = number
            textSize = 30f
            typeface = MatteTokens.typefaceMedium(ctx)
            fontFeatureSettings = "tnum"
            letterSpacing = MatteTokens.TRACK_TIGHT
            includeFontPadding = false
            setTextColor(MatteTokens.white(0.95f))
            setTextIsSelectable(true)
            highlightColor = Color.rgb(0x3A, 0x3A, 0x3A)
            contentDescription = "bKash number ${number.toCharArray().joinToString(" ")}"
        })
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, MatteTokens.dp(ctx, 20f).toInt(), 0, 0)
        }
        val dialogHolder = arrayOfNulls<BottomSheetDialog>(1)
        val copy = pill(ctx, R.drawable.ic_e_copy, ctx.getString(R.string.coffee_copy)) {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("bKash", number))
            val host = dialogHolder[0]?.window?.decorView ?: activity.findViewById(android.R.id.content)
            snackbar(host, ctx.getString(R.string.coffee_copied)).show()
        }
        (copy as? MattePill)?.isPrimary = true
        row.addView(copy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(View(ctx), LinearLayout.LayoutParams(MatteTokens.dp(ctx, 12f).toInt(), 1))
        val close = pill(ctx, 0, ctx.getString(R.string.coffee_close)) { dialogHolder[0]?.dismiss() }
        close.gravity = Gravity.CENTER
        row.addView(close, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(row)
        val d = dialog(activity, col)
        dialogHolder[0] = d
        d.show()
    }
}
