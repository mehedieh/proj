package com.mehedi.fndrcam

import android.app.Activity
import android.graphics.Color
import android.view.View
import android.os.Build
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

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

    /**
     * Full-screen camera: content draws edge-to-edge into the cutout, bars
     * are transparent and hidden (swipe reveals them transiently). Root is
     * NOT padded — the preview fills the display; [onInsets] reports the
     * status/cutout top and navigation bottom in px so overlay controls
     * can keep clear of the notch and gesture bar. Insets are returned
     * unconsumed so Compose children can read them too.
     */
    fun fullScreen(activity: Activity, root: View, onInsets: (topPx: Int, bottomPx: Int) -> Unit) {
        val window = activity.window
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        root.setPadding(0, 0, 0, 0)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            onInsets(bars.top, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
        hideBars(activity)
    }

    /** Re-hide bars after resume / transient swipe reveal. */
    fun hideBars(activity: Activity) {
        WindowInsetsControllerCompat(activity.window, activity.window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}
