package com.mehedi.fndrcam.editor.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.R as MaterialR
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.snackbar.Snackbar
import com.mehedi.fndrcam.R

/** Bottom sheets in the matte style (28dp top radius, translucent matte surface). */
object Sheets {

    fun dialog(activity: Activity, content: View): BottomSheetDialog {
        val d = BottomSheetDialog(activity)
        val wrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = MatteDrawable(activity, MatteDrawable.SHEET)
            val p = MatteTokens.dp(activity, 20f).toInt()
            setPadding(p, MatteTokens.dp(activity, 12f).toInt(), p, MatteTokens.dp(activity, 28f).toInt())
            val handle = View(activity).apply {
                background = MatteDrawable(activity, MatteDrawable.PILL).apply { selectedFill = true }
                alpha = 0.45f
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
        textSize = MatteTokens.TYPE_TITLE + 2
        typeface = MatteTokens.typefaceMedium
        setTextColor(MatteTokens.white(MatteTokens.CONTENT_ALPHA))
        setPadding(0, 0, 0, MatteTokens.dp(ctx, 8f).toInt())
    }

    fun body(ctx: Context, text: String, alpha: Float = MatteTokens.SECONDARY_ALPHA): TextView = TextView(ctx).apply {
        this.text = text
        textSize = MatteTokens.TYPE_BODY
        typeface = MatteTokens.typeface
        setTextColor(MatteTokens.white(alpha))
        setLineSpacing(0f, 1.2f)
    }

    fun pill(ctx: Context, icon: Int, text: String, onClick: () -> Unit): MattePill = MattePill(ctx).apply {
        set(icon, text, null)
        setOnClickListener { onClick() }
    }

    /** "Buy me a coffee": thank-you line, bKash number in large type, copy and close. No payment SDK. */
    fun coffee(activity: Activity) {
        val ctx = activity
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(title(ctx, ctx.getString(R.string.coffee_title)))
        col.addView(body(ctx, ctx.getString(R.string.coffee_thanks)))
        col.addView(TextView(ctx).apply {
            text = ctx.getString(R.string.coffee_via)
            textSize = MatteTokens.TYPE_LABEL
            setTextColor(MatteTokens.white(MatteTokens.SECONDARY_ALPHA))
            setPadding(0, MatteTokens.dp(ctx, 20f).toInt(), 0, MatteTokens.dp(ctx, 4f).toInt())
        })
        val number = ctx.getString(R.string.bkash_number)
        col.addView(TextView(ctx).apply {
            text = number
            textSize = 30f
            typeface = MatteTokens.typefaceMedium
            fontFeatureSettings = "tnum"
            letterSpacing = 0.02f
            setTextColor(MatteTokens.white(0.95f))
            setTextIsSelectable(true)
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
            Snackbar.make(host, ctx.getString(R.string.coffee_copied), Snackbar.LENGTH_SHORT).show()
        }
        copy.isSelected = true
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
