package com.mehedi.fndrcam

import android.app.Activity
import android.graphics.Color
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Apps targeting Android 15+ are always drawn edge-to-edge (behind the status and navigation
 * bars). These screens were designed to sit between the bars, so their root view is padded by the
 * bar and cutout insets and the bars themselves show black, as before. The editor handles insets
 * itself (see EditorActivity.edgeToEdge).
 */
object SystemBars {
    fun fit(activity: Activity, root: View) {
        activity.window.decorView.setBackgroundColor(Color.BLACK)
        val l = root.paddingLeft
        val t = root.paddingTop
        val r = root.paddingRight
        val b = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(l + bars.left, t + bars.top, r + bars.right, b + bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(root)
    }
}
