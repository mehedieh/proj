package com.mehedi.fndrcam.editor

import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.exifinterface.media.ExifInterface
import com.mehedi.fndrcam.CropActivity
import com.mehedi.fndrcam.Look
import com.mehedi.fndrcam.LutLibrary
import com.mehedi.fndrcam.R
import com.mehedi.fndrcam.databinding.ActivityEditorBinding
import com.mehedi.fndrcam.editor.ui.ColorWheelView
import com.mehedi.fndrcam.editor.ui.CurveView
import com.mehedi.fndrcam.editor.ui.EditSlider
import com.mehedi.fndrcam.editor.ui.MatteChip
import com.mehedi.fndrcam.editor.ui.MatteIconButton
import com.mehedi.fndrcam.editor.ui.MattePill
import com.mehedi.fndrcam.editor.ui.MatteSegmentedControl
import com.mehedi.fndrcam.editor.ui.MatteSheet
import com.mehedi.fndrcam.editor.ui.MatteTokens
import com.mehedi.fndrcam.editor.ui.Sheets
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/**
 * Photo editor. Non-destructive: the original is never modified; the edit is stored as JSON keyed
 * by the photo's URI and rendered live on the GPU. Export writes a new file.
 */
class EditorActivity : AppCompatActivity() {

    internal lateinit var b: ActivityEditorBinding
    internal lateinit var store: EditStore
    internal lateinit var uri: Uri
    internal var history = History()
    internal var state = EditState()
        private set

    internal var proxy: Bitmap? = null
    internal var guides: Imaging.Guides? = null
    internal var fullW = 0
    internal var fullH = 0
    private var displayName = "Photo"
    internal var looks: List<Look> = emptyList()
    private var loadedLutFor: String? = null
    internal val io = Executors.newFixedThreadPool(2)
    /** One thread for preview processing (pixel tools, mask maps), so results arrive in order. */
    internal val work = Executors.newSingleThreadExecutor()
    internal lateinit var tools: ToolsController
    internal val overlay get() = b.toolOverlay
    /** The decoded proxy before retouch / censor / blur. [proxy] is the processed one. */
    private var baseProxy: Bitmap? = null
    /** Processed proxy scaled down for mask maps (luma / colour masks read it). */
    @Volatile private var mapCache: Triple<IntArray, Int, Int>? = null
    /** Current mask map, also handed to the exporter. */
    @Volatile internal var localMap: Triple<IntArray, Int, Int>? = null
    private var pixelGen = 0
    private var maskGen = 0
    internal val ui = Handler(Looper.getMainLooper())

    private var category = 0
    internal val currentCategory get() = category
    private val categories = listOf(
        Triple(R.drawable.ic_e_light, "Light", "Basic"),
        Triple(R.drawable.ic_e_color, "Color", "Mixer"),
        Triple(R.drawable.ic_e_effects, "Effects", "Detail"),
        Triple(R.drawable.ic_e_looks, "Looks", "Profiles"),
        Triple(R.drawable.ic_e_tools, "Tools", "6 tools")
    )
    private var curveChannel = 0
    private var hslBand = 0
    internal var histPinned = false
    private var clipOverlay = false
    private lateinit var looksPanel: LooksPanel
    private val saveLater = Runnable { if (::uri.isInitialized) store.save(uri, state) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityEditorBinding.inflate(layoutInflater)
        setContentView(b.root)
        onBackPressedDispatcher.addCallback(this, backCallback)
        store = EditStore(this)
        looksPanel = LooksPanel(this)
        tools = ToolsController(this)

        val u = intent.getStringExtra("uri")?.let { Uri.parse(it) } ?: intent.data
        if (u == null) { showError("No photo to edit."); return }
        uri = u

        edgeToEdge()
        adaptLayout()

        b.backButtonSetup()
        b.historyBtn.setOnClickListener { showHistory() }
        b.infoBtn.setOnClickListener { showInfo() }
        b.shareBtn.setOnClickListener { ExportSheet(this).show() }
        b.sheet.hostHeight = { b.root.height }
        b.sheet.onHeightChanged = { updatePhotoInsets() }
        // the panel never grows over the top bar, and leaves a strip of photo visible on phones
        b.sheet.maxHeight = {
            val rootH = b.root.height
            val catH = (b.categoryRow.parent as? View)?.height ?: dp(56)
            val above = b.topBar.bottom + catH + b.bottomArea.paddingBottom + dp(8)
            // keep a real view of the photo: at least 220dp or 30% of the screen
            val photoStrip = if (wide) 0 else max(dp(220), (rootH * 0.30f).toInt())
            rootH - above - photoStrip
        }
        b.bottomArea.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updatePhotoInsets() }
        b.topBar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updatePhotoInsets() }
        // size the panel once the window has its real height (before that, every height is 0)
        b.root.post { if (!wide) b.sheet.snapTo(MatteSheet.Snap.HALF, false) }
        // rotation / split-screen / keyboard: re-fit the panel to the new window
        b.root.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop && oldBottom != 0) b.sheet.post { b.sheet.refit() }
        }
        b.glView.onHistogram = { h, top, bottom -> runOnUiThread { onHistogram(h, top, bottom) } }
        b.glView.onGlError = { msg -> runOnUiThread { showError(msg) } }
        setupGestures()
        // the panel is usable at once; values are filled in when the saved edit loads
        showCategory(0)
        overlay.imageRect = { b.glView.imageRectOnScreen() }
        overlay.passThrough = { e -> viewerTouch(e) }
        b.glView.onViewChanged = { overlay.invalidate() }
        buildCategories()
        load()
    }

    private fun ActivityEditorBinding.backButtonSetup() {
        backBtn.setOnClickListener { finish() }
    }

    /** Back closes an open tool first, then leaves the editor (edits are saved). Android 16-safe. */
    private val backCallback = object : androidx.activity.OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (::tools.isInitialized && tools.active != null) { tools.close(); return }
            isEnabled = false
            onBackPressedDispatcher.onBackPressed()
            isEnabled = true
        }
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(saveLater)
        if (::uri.isInitialized) store.save(uri, state)
        b.glView.onPause()
    }

    override fun onResume() {
        super.onResume()
        b.glView.onResume()
    }

    override fun onDestroy() {
        io.shutdownNow()
        work.shutdownNow()
        super.onDestroy()
    }

    // ---------- layout ----------
    private fun edgeToEdge() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        ViewCompat.setOnApplyWindowInsetsListener(b.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            b.topBar.setPadding(bars.left + dp(8), bars.top + dp(6), bars.right + dp(8), dp(6))
            // the whole panel (category row + sheet) sits above the navigation bar
            b.bottomArea.setPadding(bars.left, 0, bars.right, bars.bottom)
            (b.histView.layoutParams as FrameLayout.LayoutParams).topMargin = bars.top + dp(64)
            (b.originalChip.layoutParams as FrameLayout.LayoutParams).topMargin = bars.top + dp(66)
            insets
        }
    }

    private var wide = false
    internal val isWide get() = wide

    /** The photo fits into the space between the top bar and the panel, never under them. */
    private fun updatePhotoInsets() {
        val rootH = b.root.height
        if (rootH == 0) return
        val top = b.topBar.bottom
        // the thumbnail sits exactly where the photo will be
        if (wide) b.placeholder.setPadding(0, top, b.bottomArea.width, 0) else b.placeholder.setPadding(0, top, 0, b.bottomArea.height)
        if (wide) {
            b.glView.setInsets(0, top, b.bottomArea.width, 0)
        } else {
            // bottomArea.top moves while the sheet is resized; use its live height instead
            val bottom = b.bottomArea.height
            b.glView.setInsets(0, top, 0, bottom)
        }
    }

    /** Tablets, foldables and landscape: the tool panel docks to the side. */
    private fun adaptLayout() {
        val c = resources.configuration
        wide = c.screenWidthDp >= 720 || (c.orientation == Configuration.ORIENTATION_LANDSCAPE && c.screenWidthDp >= 560)
        if (!wide) return
        val lp = b.bottomArea.layoutParams as FrameLayout.LayoutParams
        lp.width = dp(400)
        lp.height = ViewGroup.LayoutParams.MATCH_PARENT
        lp.gravity = Gravity.END or Gravity.BOTTOM
        b.bottomArea.layoutParams = lp
        b.bottomArea.gravity = Gravity.BOTTOM
        b.sheet.post { b.sheet.snapTo(MatteSheet.Snap.FULL, false) }
    }

    internal fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ---------- loading ----------
    private fun load() {
        b.shimmer.visibility = View.VISIBLE
        b.glView.onFirstImage = {
            // the real photo is on screen: drop the thumbnail
            b.placeholder.animate().alpha(0f).setDuration(120).withEndAction { b.placeholder.visibility = View.GONE }.start()
        }
        io.execute {
            // thumbnail first (MediaStore keeps these cached): something to look at within a frame or two
            try {
                val t = contentResolver.loadThumbnail(uri, android.util.Size(768, 768), null)
                runOnUiThread { if (b.placeholder.visibility == View.VISIBLE) { b.placeholder.setImageBitmap(t); b.shimmer.visibility = View.GONE } }
            } catch (e: Exception) {}
        }
        io.execute {
            try {
                readTitle()
                looks = LutLibrary.all(this)
                val screen = max(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
                val target = min(2048, max(1280, screen))
                // instant: cached preview from an earlier session
                var p = store.cachedPreview(uri)
                val (fw, fh) = fullSize()
                if (p == null) {
                    p = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
                        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val w = info.size.width; val h = info.size.height
                        val s = min(1f, target.toFloat() / max(w, h))
                        if (s < 1f) d.setTargetSize(max(1, (w * s).toInt()), max(1, (h * s).toInt()))
                    }.let { if (it.config != Bitmap.Config.ARGB_8888) it.copy(Bitmap.Config.ARGB_8888, false) else it }
                    store.cachePreview(uri, p)
                }
                val base = p!!
                var s = store.load(uri)
                if (s.isIdentity) {
                    // optional: auto-apply a chosen look to photos opened for the first time
                    store.exportPrefs().getString("autoLook", null)?.let { id -> s = EditState(lookId = id) }
                }
                val px = IntArray(base.width * base.height)
                base.getPixels(px, 0, base.width, 0, 0, base.width, base.height)
                // retouch / censor / blur from an earlier session
                if (s.local.hasPixelOps) com.mehedi.fndrcam.editor.local.PixelOps.apply(s.local, px, base.width, base.height)
                val bmp = if (s.local.hasPixelOps) Bitmap.createBitmap(px, base.width, base.height, Bitmap.Config.ARGB_8888) else base
                val g = Imaging.guides(px, bmp.width, bmp.height)
                mapCache = scaledForMap(bmp)
                lastPixelKey = s.local.pixelKey
                runOnUiThread {
                    baseProxy = base; proxy = bmp; guides = g
                    fullW = if (fw > 0) fw else bmp.width; fullH = if (fh > 0) fh else bmp.height
                    b.shimmer.visibility = View.GONE
                    b.glView.setImage(bmp, g, fullW, fullH)
                    history = History(s)
                    setState(s, null, false)
                    b.glView.setFrame(s.local.frame)
                    scheduleMaskMap()
                    showCategory(category)
                }
            } catch (e: OutOfMemoryError) {
                runOnUiThread { showError("Not enough memory to open this photo.") }
            } catch (e: Exception) {
                e.printStackTrace()
                runOnUiThread { showError("This photo couldn't be opened (${e.javaClass.simpleName}).") }
            }
        }
    }

    private fun fullSize(): Pair<Int, Int> {
        var w = 0; var h = 0
        try {
            val src = ImageDecoder.createSource(contentResolver, uri)
            // decode the header only: the listener reads the size and aborts the decode
            ImageDecoder.decodeDrawable(src) { d, info, _ ->
                w = info.size.width; h = info.size.height
                d.setTargetSize(1, 1)
            }
        } catch (e: Exception) {}
        return w to h
    }

    private fun readTitle() {
        var name: String? = null
        var date = 0L
        var mime: String? = null
        try {
            contentResolver.query(uri, arrayOf(MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATE_TAKEN, MediaStore.Images.Media.MIME_TYPE), null, null, null)?.use { c ->
                if (c.moveToFirst()) { name = c.getString(0); date = c.getLong(1); mime = c.getString(2) }
            }
        } catch (e: Exception) {}
        val n = name ?: uri.lastPathSegment ?: "Photo"
        displayName = n
        val raw = mime?.contains("dng", true) == true || n.endsWith(".dng", true)
        runOnUiThread {
            b.fileName.text = n
            b.rawBadge.visibility = if (raw) View.VISIBLE else View.GONE
            b.dateText.text = if (date > 0) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(date)) else ""
        }
    }

    internal fun showError(msg: String) {
        b.shimmer.visibility = View.GONE
        b.errorText.text = msg + "\n\nThe original photo is unchanged."
        b.errorText.visibility = View.VISIBLE
        b.bottomArea.visibility = View.GONE
    }

    // ---------- state ----------
    /** Every change goes through here. [label] != null and [finished] = one undo step. */
    internal fun setState(s: EditState, label: String?, finished: Boolean) {
        val lookChanged = s.lookId != state.lookId || loadedLutFor == null
        val prevLocal = state.local
        // B&W on/off changes which sliders the Color panel shows: rebuild it next time
        if ((state[P.BW] > 0.5f) != (s[P.BW] > 0.5f)) panelCache.remove(1)
        state = s
        b.glView.setState(s)
        if (s.local != prevLocal) onLocalChanged(prevLocal, s.local)
        if (lookChanged) loadLut(s.lookId)
        if (finished && label != null) {
            history.commit(label, s)
            ui.removeCallbacks(saveLater)
            ui.postDelayed(saveLater, 600)
            refreshCategoryBadges()   // subtitle text only (cheap)
        }
    }

    internal fun replaceState(s: EditState, label: String) {
        setState(s, label, true)
        showCategory(category) // controls show the new values
    }

    // ---------- local tools: preview processing ----------
    private var lastPixelKey: Any? = null

    private fun onLocalChanged(old: com.mehedi.fndrcam.editor.local.LocalOps, new: com.mehedi.fndrcam.editor.local.LocalOps) {
        if (new.frame != old.frame) b.glView.setFrame(new.frame)
        if (new.pixelKey != lastPixelKey) schedulePixels()
        else if (new.masks != old.masks) scheduleMaskMap()
        if (::tools.isInitialized) tools.onStateChanged()
    }

    /** Re-runs retouch / censor / blur on the proxy (background, newest request wins). */
    private fun schedulePixels() {
        val base = baseProxy ?: return
        val ops = state.local
        lastPixelKey = ops.pixelKey
        val gen = ++pixelGen
        b.shimmer.visibility = View.GONE
        work.execute {
            if (gen != pixelGen) return@execute
            try {
                val w = base.width; val h = base.height
                val px = IntArray(w * h)
                base.getPixels(px, 0, w, 0, 0, w, h)
                com.mehedi.fndrcam.editor.local.PixelOps.apply(ops, px, w, h)
                if (gen != pixelGen) return@execute
                val g = Imaging.guides(px, w, h)
                val out = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
                mapCache = scaledForMap(out)
                runOnUiThread {
                    if (gen != pixelGen) return@runOnUiThread
                    proxy = out; guides = g
                    b.glView.updateSource(out, g)
                    scheduleMaskMap()
                    tools.updateMaskPreview()
                }
            } catch (e: OutOfMemoryError) {
                runOnUiThread { toast("Not enough memory for this preview") }
            }
        }
    }

    /** Rebuilds the mask map the shader reads. Cheap (map is ~384 px), so it follows slider drags. */
    internal fun scheduleMaskMap() {
        val masks = state.local.masks
        val gen = ++maskGen
        work.execute {
            if (gen != maskGen) return@execute
            val mc = mapCache
            val map = if (masks.any { it.hasEffect } && mc != null) {
                com.mehedi.fndrcam.editor.local.MaskRaster.encode(masks, mc.second, mc.third, mc.first)?.let { Triple(it, mc.second, mc.third) }
            } else null
            if (gen != maskGen) return@execute
            localMap = map
            b.glView.setLocalMap(map?.first, map?.second ?: 0, map?.third ?: 0)
        }
    }

    private fun scaledForMap(bmp: Bitmap): Triple<IntArray, Int, Int> {
        val s = min(1f, 384f / max(bmp.width, bmp.height))
        val w = max(1, (bmp.width * s).toInt()); val h = max(1, (bmp.height * s).toInt())
        val sm = if (s < 1f) Bitmap.createScaledBitmap(bmp, w, h, true) else bmp
        val px = IntArray(w * h)
        sm.getPixels(px, 0, w, 0, 0, w, h)
        if (sm !== bmp) sm.recycle()
        return Triple(px, w, h)
    }

    internal fun mapPixels(): Triple<IntArray, Int, Int>? = mapCache

    /** The processed proxy's pixels (call off the UI thread). */
    internal fun proxyPixels(): Triple<IntArray, Int, Int>? {
        val p = proxy ?: return null
        val px = IntArray(p.width * p.height)
        p.getPixels(px, 0, p.width, 0, 0, p.width, p.height)
        return Triple(px, p.width, p.height)
    }

    internal fun samplePixel(nx: Float, ny: Float): Int {
        val p = proxy ?: return Color.GRAY
        return p.getPixel((nx * (p.width - 1)).toInt().coerceIn(0, p.width - 1), (ny * (p.height - 1)).toInt().coerceIn(0, p.height - 1))
    }

    /** Moves through history without recording a new step. */
    internal fun restore(s: EditState) {
        setState(s, null, false)
        ui.removeCallbacks(saveLater)
        ui.postDelayed(saveLater, 600)
        showCategory(category)
    }

    private fun loadLut(id: String?) {
        loadedLutFor = id ?: ""
        if (id == null) { b.glView.setLut(null); return }
        val look = looks.firstOrNull { it.id == id }
        val src = look?.source ?: run { b.glView.setLut(null); return }
        io.execute {
            val bmp = try { LutLibrary.open(this, src).use { BitmapFactory.decodeStream(it) } } catch (e: Exception) { null }
            runOnUiThread {
                if (state.lookId == id) b.glView.setLut(bmp)
                if (bmp == null) Toast.makeText(this, "That look couldn't be loaded", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // ---------- gestures ----------
    private lateinit var scaleDetector: ScaleGestureDetector
    private lateinit var gestureDetector: GestureDetector
    private var holding = false
    private var lastFx = 0f
    private var lastFy = 0f

    private fun setupGestures() {
        scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: ScaleGestureDetector): Boolean { lastFx = d.focusX; lastFy = d.focusY; return true }
            override fun onScale(d: ScaleGestureDetector): Boolean {
                b.glView.zoomBy(d.scaleFactor, d.focusX, d.focusY)
                // two fingers also pan
                b.glView.panBy(d.focusX - lastFx, d.focusY - lastFy)
                lastFx = d.focusX; lastFy = d.focusY
                return true
            }
        })
        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onDoubleTap(e: MotionEvent): Boolean { b.glView.toggleZoom(e.x, e.y); return true }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (e2.pointerCount == 1) b.glView.panBy(-dx, -dy); return true
            }
            override fun onLongPress(e: MotionEvent) {
                if (tools.active != null) return
                holding = true
                b.glView.setBypass(true)
                b.originalChip.visibility = View.VISIBLE
                b.glView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            }
        })
        b.glView.setOnTouchListener { v, e ->
            viewerTouch(e)
            if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
            true
        }
    }

    /** Photo gestures: pinch zoom, pan, double tap, hold for the original. Also fed by the tool overlay. */
    internal fun viewerTouch(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        if (!scaleDetector.isInProgress) gestureDetector.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (holding) { holding = false; b.glView.setBypass(false); b.originalChip.visibility = View.GONE }
        }
        return true
    }

    private fun onHistogram(h: Array<IntArray>, top: Float, bottom: Float) {
        b.histView.set(h)
        // keep matte controls readable over very light photos
        val boost = top > 0.72f || bottom > 0.72f
        if (boost != MatteTokens.boost) {
            MatteTokens.boost = boost
            b.topBar.invalidateAllChildren(); b.categoryRow.invalidateAllChildren(); b.sheet.invalidate()
        }
    }

    private fun ViewGroup.invalidateAllChildren() {
        for (i in 0 until childCount) { getChildAt(i).invalidate(); getChildAt(i).background?.invalidateSelf() }
    }

    // ---------- categories ----------
    private fun buildCategories() {
        val row = b.categoryRow
        row.removeAllViews()
        for ((i, c) in categories.withIndex()) {
            if (i == category) {
                val pill = MattePill(this).apply {
                    set(c.first, c.second, subtitleFor(i))
                    isSelected = true
                }
                row.addView(pill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply { marginEnd = dp(6) })
                selectedPill = pill
            } else {
                val btn = MatteIconButton(this).apply {
                    setImageResource(c.first)
                    contentDescription = c.second
                    setOnClickListener { showCategory(i) }
                }
                row.addView(btn, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(6) })
            }
        }
    }

    private fun subtitleFor(i: Int): String = when (i) {
        0 -> if (state.changedIn(Group.LIGHT) + state.changedIn(Group.CURVE) > 0) "Basic · edited" else "Basic"
        1 -> "Mixer"
        2 -> "Detail"
        3 -> if (looksPanel.mode == 1) "Presets" else "Profiles"
        else -> if (::tools.isInitialized && tools.active != null) tools.active!!.title else "6 tools"
    }

    private var selectedPill: MattePill? = null

    /** Updates the selected category's subtitle in place (no rebuild, no animation). */
    internal fun refreshCategoryBadges() {
        val c = categories.getOrNull(category) ?: return
        selectedPill?.set(c.first, c.second, subtitleFor(category))
    }

    // Built panels are kept and re-used: switching tabs or undoing only updates values in place.
    private val panelCache = HashMap<Int, View>()

    /** Pushes the current state into every control of a cached panel (sliders, curve, wheels, WB). */
    private fun syncPanel(v: View) {
        when (v) {
            is EditSlider -> (v.tag as? P)?.let { v.setValue(state[it]) }
            is CurveView -> if (v.tag == "curve") v.points = state.curves.channel(curveChannel)
            is ColorWheelView -> (v.tag as? Pair<*, *>)?.let { (h, sat) -> if (h is P && sat is P) v.set(state[h], state[sat]) }
            is MatteSegmentedControl -> if (v.tag == "wb") v.select(if (state[P.TEMP] != 0f || state[P.TINT] != 0f) 2 else 0, false)
            is ViewGroup -> for (k in 0 until v.childCount) syncPanel(v.getChildAt(k))
        }
    }

    internal fun showCategory(i: Int, keepScroll: Boolean = false) {
        if (i != 4 && ::tools.isInitialized && tools.active != null) tools.close(showList = false)
        val newTab = i != category || b.categoryRow.childCount == 0
        category = i
        if (newTab) buildCategories() else refreshCategoryBadges()
        val host = b.sheet.content
        val current = host.getChildAt(0)
        val oldScroll = (current as? ScrollView)?.scrollY ?: 0
        // Light / Color / Effects are built once and kept; Looks and Tools change shape, so they rebuild
        val cacheable = i in 0..2
        var v = if (cacheable) panelCache[i] else null
        if (v != null) {
            syncPanel(v)
        } else {
            v = when (i) {
                0 -> scroll(lightPanel())
                1 -> scroll(colorPanel())
                2 -> scroll(effectsPanel())
                3 -> looksPanel.build()
                else -> if (tools.active != null) tools.panel() else scroll(toolsPanel())
            }
            if (cacheable) panelCache[i] = v
        }
        if (current !== v) {
            host.removeAllViews()
            (v.parent as? ViewGroup)?.removeView(v)
            host.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        if (keepScroll && v !== current) (v as? ScrollView)?.let { sv -> sv.post { sv.scrollTo(0, oldScroll) } }
        if (newTab) {
            // quick fade only (the old translate + rebuild made switching feel slow)
            v.animate().cancel()
            v.alpha = 0.35f
            v.animate().alpha(1f).setDuration(MatteTokens.dur(this, 110)).start()
        }
        // a collapsed panel can't show its content: open it to half when a panel is chosen
        if (!wide && b.sheet.snap == MatteSheet.Snap.COLLAPSED && newTab) b.sheet.snapTo(MatteSheet.Snap.HALF, true)
    }

    private fun scroll(content: View): ScrollView = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        addView(content)
    }

    internal fun column(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), 0, dp(16), dp(24))
    }

    internal fun header(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = MatteTokens.TYPE_CAPTION
        typeface = MatteTokens.typefaceSemiBold(this@EditorActivity)
        letterSpacing = MatteTokens.TRACK_CAPS
        includeFontPadding = false
        maxLines = 1
        setTextColor(MatteTokens.white(MatteTokens.SECONDARY_ALPHA))
        setPadding(0, dp(16), 0, dp(4))
    }

    /** A precision slider bound to one parameter. */
    internal fun slider(p: P, glyph: String = "", label: String = p.label): EditSlider = EditSlider(this).apply {
        tag = p   // lets syncPanel() update it in place
        configure(label, glyph, p.min, p.max, p.def, p.decimals, if (p == P.LOOK_AMOUNT) "%" else "")
        setValue(state[p])
        onChange = { v, done -> setState(state.with(p, v), label, done) }
    }

    // ---------- Light ----------
    private fun lightPanel(): View {
        val c = column()
        c.addView(slider(P.EXPOSURE, "☀"))
        c.addView(slider(P.CONTRAST, "◐"))
        c.addView(slider(P.HIGHLIGHTS, "◓"))
        c.addView(slider(P.SHADOWS, "◒"))
        c.addView(slider(P.WHITES, "○"))
        c.addView(slider(P.BLACKS, "●"))

        c.addView(header("Tone curve"))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val curve = CurveView(this).apply { tag = "curve" }
        val names = listOf("RGB", "R", "G", "B")
        val colors = listOf(Color.WHITE, Color.rgb(255, 90, 80), Color.rgb(90, 220, 110), Color.rgb(90, 140, 255))
        val chipViews = ArrayList<MatteChip>()
        fun selectChannel(i: Int) {
            curveChannel = i
            chipViews.forEachIndexed { k, v -> v.isSelected = k == i }
            curve.channelColor = colors[i]
            curve.points = state.curves.channel(i)
        }
        for ((i, n) in names.withIndex()) {
            val chip = MatteChip(this).apply {
                text = n
                contentDescription = "Curve channel $n"
                setOnClickListener { selectChannel(i) }
            }
            chipViews.add(chip)
            chips.addView(chip, LinearLayout.LayoutParams(dp(52), dp(40)).apply { bottomMargin = dp(6) })
        }
        curve.onChange = { pts, done ->
            setState(state.copy(curves = state.curves.with(curveChannel, pts)), "Tone curve", done)
        }
        row.addView(chips)
        row.addView(curve, LinearLayout.LayoutParams(0, dp(184), 1f).apply { marginStart = dp(10) })
        c.addView(row)
        selectChannel(curveChannel)
        val reset = Sheets.pill(this, R.drawable.ic_e_undo, "Reset curve") {
            replaceState(state.copy(curves = Curves()), "Reset curve")
        }
        c.addView(reset, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        c.addView(header("Histogram"))
        val hrow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val pin = MattePill(this).apply {
            set(R.drawable.ic_e_histogram, "Pin histogram", null)
            isSelected = histPinned
            setOnClickListener {
                histPinned = !histPinned; isSelected = histPinned
                b.histView.visibility = if (histPinned) View.VISIBLE else View.GONE
            }
        }
        val clip = MattePill(this).apply {
            set(0, "Clipping", null)
            isSelected = clipOverlay
            setOnClickListener {
                clipOverlay = !clipOverlay; isSelected = clipOverlay
                b.glView.setClipOverlay(clipOverlay)
            }
        }
        hrow.addView(pin); hrow.addView(View(this), LinearLayout.LayoutParams(dp(8), 1)); hrow.addView(clip)
        c.addView(hrow)
        return c
    }

    // ---------- Color ----------
    private fun colorPanel(): View {
        val c = column()
        c.addView(header("White balance"))
        val wb = MatteSegmentedControl(this).apply { tag = "wb" }
        val custom = state[P.TEMP] != 0f || state[P.TINT] != 0f
        wb.setOptions(listOf("As shot", "Auto", "Custom"), if (custom) 2 else 0)
        wb.onSelect = { i ->
            when (i) {
                0 -> replaceState(state.with(P.TEMP, 0f).with(P.TINT, 0f), "White balance: as shot")
                1 -> {
                    val p = proxy
                    if (p != null) {
                        val px = IntArray(p.width * p.height)
                        p.getPixels(px, 0, p.width, 0, 0, p.width, p.height)
                        val (t, ti) = Imaging.autoWhiteBalance(px)
                        replaceState(state.with(P.TEMP, t).with(P.TINT, ti), "White balance: auto")
                    }
                }
                else -> {}
            }
        }
        c.addView(wb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
        c.addView(slider(P.TEMP, "K"))
        c.addView(slider(P.TINT, "±"))

        c.addView(header("Color"))
        c.addView(slider(P.VIBRANCE))
        c.addView(slider(P.SATURATION))
        c.addView(slider(P.HUE))

        c.addView(header("Color mixer"))
        // 8 equal slots across the full width: dots never overflow or get clipped
        val bands = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val bandColors = listOf("#FF453A", "#FF9F0A", "#FFD60A", "#32D74B", "#64D2FF", "#0A84FF", "#BF5AF2", "#FF2D92")
        val sliders = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val dots = ArrayList<View>()
        val bandName = TextView(this).apply {
            textSize = MatteTokens.TYPE_LABEL; typeface = MatteTokens.typefaceSemiBold(this@EditorActivity)
            letterSpacing = MatteTokens.TRACK_LABEL; includeFontPadding = false; maxLines = 1
            setTextColor(MatteTokens.white(MatteTokens.CONTENT_ALPHA)); setPadding(0, dp(8), 0, dp(4))
        }
        fun dotBg(col: Int, on: Boolean) = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(col)
            setStroke(dp(if (on) 3 else 1), if (on) Color.WHITE else MatteTokens.white(0.25f))
        }
        fun showBand(i: Int) {
            hslBand = i
            dots.forEachIndexed { k, v ->
                v.background = dotBg(Color.parseColor(bandColors[k]), k == i)
                v.alpha = if (k == i) 1f else 0.7f
            }
            val name = P.HSL_BANDS[i]
            bandName.text = name
            sliders.removeAllViews()
            sliders.addView(slider(P.hue[i], "", "Hue"))
            sliders.addView(slider(P.sat[i], "", "Saturation"))
            sliders.addView(slider(P.lum[i], "", "Luminance"))
        }
        for ((i, col) in bandColors.withIndex()) {
            val slot = FrameLayout(this)
            val dot = View(this).apply {
                contentDescription = P.HSL_BANDS[i]
                isClickable = true
                setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK); showBand(i) }
            }
            slot.addView(dot, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER))
            dots.add(dot)
            bands.addView(slot, LinearLayout.LayoutParams(0, dp(44), 1f))
        }
        c.addView(bands, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        c.addView(bandName)
        c.addView(sliders)
        showBand(hslBand)

        c.addView(header("Color grading"))
        val wheels = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun wheel(title: String, hp: P, sp: P): ColorWheelView = ColorWheelView(this).apply {
            this.title = title
            tag = hp to sp
            set(state[hp], state[sp])
            contentDescription = "$title color wheel"
            onChange = { h, s, done -> setState(state.with(hp, h).with(sp, s), "Color grading", done) }
        }
        wheels.addView(wheel("Shadows", P.GS_HUE, P.GS_SAT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        wheels.addView(wheel("Midtones", P.GM_HUE, P.GM_SAT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        wheels.addView(wheel("Highlights", P.GH_HUE, P.GH_SAT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        c.addView(wheels)
        c.addView(slider(P.G_BALANCE))
        c.addView(slider(P.G_BLEND))

        c.addView(header("Black & white"))
        val bwOn = state[P.BW] > 0.5f
        val bwPill = MattePill(this).apply {
            set(0, if (bwOn) "Black & white: on" else "Black & white: off", null)
            isSelected = bwOn
            setOnClickListener { replaceState(state.with(P.BW, if (bwOn) 0f else 1f), "Black & white") }
        }
        c.addView(bwPill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (bwOn) for (g in P.gray) c.addView(slider(g))
        return c
    }

    // ---------- Effects ----------
    private fun effectsPanel(): View {
        val c = column()
        c.addView(header("Presence"))
        c.addView(slider(P.TEXTURE)); c.addView(slider(P.CLARITY)); c.addView(slider(P.STRUCTURE)); c.addView(slider(P.DEHAZE))
        c.addView(header("Sharpening"))
        c.addView(slider(P.SHARP_AMOUNT, "", "Amount")); c.addView(slider(P.SHARP_RADIUS))
        c.addView(slider(P.SHARP_DETAIL)); c.addView(slider(P.SHARP_MASK))
        c.addView(header("Noise reduction"))
        c.addView(slider(P.NR_LUMA, "", "Luminance")); c.addView(slider(P.NR_COLOR, "", "Color"))
        c.addView(header("Grain"))
        c.addView(slider(P.GRAIN, "", "Amount")); c.addView(slider(P.GRAIN_SIZE, "", "Size")); c.addView(slider(P.GRAIN_ROUGH))
        c.addView(header("Finishing"))
        c.addView(slider(P.GLOW)); c.addView(slider(P.HALATION)); c.addView(slider(P.VIGNETTE))
        return c
    }

    // ---------- Tools ----------
    private fun toolsPanel(): View {
        val c = column()
        c.addView(header("Tools"))
        data class Tool(val icon: Int, val title: String, val sub: String, val enabled: Boolean, val action: (() -> Unit)?)
        val tools = listOf(
            Tool(R.drawable.ic_e_crop, "Crop", "Ratios, free crop · saves a new copy", true) {
                startActivity(Intent(this, CropActivity::class.java).putExtra("uri", uri.toString()))
            },
            Tool(R.drawable.ic_e_crop, "Rotate", "90° turns, straighten, flip · with crop, saves a new copy", true) {
                startActivity(Intent(this, CropActivity::class.java).putExtra("uri", uri.toString()))
            },
            Tool(R.drawable.ic_e_masks, "Masks", countLabel(state.local.masks.size, "mask", "Radial, linear, brush, luminance, colour"), true) {
                this.tools.open(ToolsController.T.MASKS)
            },
            Tool(R.drawable.ic_e_retouch, "Retouch", countLabel(state.local.spots.size, "spot", "Heal spots and blemishes"), true) {
                this.tools.open(ToolsController.T.RETOUCH)
            },
            Tool(R.drawable.ic_e_effects, "Grain", if (state[P.GRAIN] > 0f) "On · amount ${state[P.GRAIN].toInt()}" else "Film grain looks: fine to heavy", true) {
                this.tools.open(ToolsController.T.GRAIN)
            },
            Tool(R.drawable.ic_e_frames, "Frames", if (state.local.frame.on) "On · ${state.local.frame.style.label}" else "Borders and canvas ratios", true) {
                this.tools.open(ToolsController.T.FRAMES)
            }
        )
        for (t in tools) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(60)
                isClickable = t.enabled
                isFocusable = true
                contentDescription = "${t.title}. ${t.sub}"
                alpha = if (t.enabled) 1f else MatteTokens.DISABLED_ALPHA + 0.15f
                setOnClickListener {
                    if (t.enabled) t.action?.invoke()
                    else Toast.makeText(this@EditorActivity, "${t.title} isn't available yet. Your edits are safe.", Toast.LENGTH_SHORT).show()
                }
            }
            val icon = MatteIconButton(this).apply {
                setImageResource(t.icon); isClickable = false; isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            row.addView(icon)
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
            texts.addView(TextView(this).apply {
                text = t.title; textSize = MatteTokens.TYPE_BODY + 1; typeface = MatteTokens.typefaceSemiBold(this@EditorActivity)
                letterSpacing = MatteTokens.TRACK_LABEL; includeFontPadding = false
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(MatteTokens.white(MatteTokens.CONTENT_ALPHA))
            })
            texts.addView(TextView(this).apply {
                text = t.sub; textSize = MatteTokens.TYPE_LABEL
                typeface = MatteTokens.typeface(this@EditorActivity)
                letterSpacing = MatteTokens.TRACK_LABEL; includeFontPadding = false
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, 0)
                setTextColor(MatteTokens.white(MatteTokens.SECONDARY_ALPHA))
            })
            row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(TextView(this).apply {
                text = if (t.enabled) "›" else "—"
                textSize = 18f
                typeface = MatteTokens.typefaceMedium(this@EditorActivity)
                includeFontPadding = false
                setPadding(dp(8), 0, dp(4), 0)
                setTextColor(MatteTokens.white(MatteTokens.SECONDARY_ALPHA))
            })
            c.addView(row)
        }
        return c
    }

    private fun countLabel(n: Int, noun: String, empty: String) = if (n == 0) empty else "$n $noun${if (n == 1) "" else "s"}"

    // ---------- History ----------
    private fun showHistory() {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Sheets.title(this, "History"))
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        var dialog: com.google.android.material.bottomsheet.BottomSheetDialog? = null
        val undo = Sheets.pill(this, R.drawable.ic_e_undo, "Undo") { restore(history.undo()); dialog?.dismiss(); showHistory() }
        undo.isEnabled = history.canUndo; undo.alpha = if (history.canUndo) 1f else MatteTokens.DISABLED_ALPHA
        val redo = Sheets.pill(this, R.drawable.ic_e_redo, "Redo") { restore(history.redo()); dialog?.dismiss(); showHistory() }
        redo.isEnabled = history.canRedo; redo.alpha = if (history.canRedo) 1f else MatteTokens.DISABLED_ALPHA
        actions.addView(undo); actions.addView(View(this), LinearLayout.LayoutParams(dp(8), 1)); actions.addView(redo)
        col.addView(actions)

        val steps = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(12), 0, dp(8)) }
        val all = history.all
        for (i in all.indices.reversed()) {
            val step = all[i]
            val current = i == history.index
            steps.addView(TextView(this).apply {
                text = (if (current) "●  " else "     ") + step.label
                textSize = MatteTokens.TYPE_BODY
                typeface = MatteTokens.typefaceMedium(this@EditorActivity)
                letterSpacing = MatteTokens.TRACK_LABEL; includeFontPadding = false
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                minHeight = dp(48)
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(if (current) MatteTokens.accent else MatteTokens.white(if (i > history.index) 0.4f else 0.85f))
                contentDescription = "Step ${i + 1}: ${step.label}" + if (current) ", current" else ""
                setOnClickListener {
                    restore(history.jumpTo(i))
                    dialog?.dismiss()
                }
            })
        }
        // the whole sheet scrolls (Sheets.dialog), so the list is never clipped
        col.addView(steps)

        col.addView(Sheets.title(this, "Edits").apply { setPadding(0, dp(12), 0, dp(8)) })
        val edits = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        edits.addView(Sheets.pill(this, R.drawable.ic_e_copy, "Copy") { pickGroups("Copy which edits?") { g -> store.copyEdits(state, g); toast("Edits copied") } })
        edits.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
        edits.addView(Sheets.pill(this, R.drawable.ic_e_paste, "Paste") {
            val clip = store.clipboard()
            if (clip == null) toast("Nothing copied yet") else { replaceState(state.applyGroups(clip.first, clip.second), "Paste edits"); dialog?.dismiss() }
        })
        edits.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
        edits.addView(Sheets.pill(this, R.drawable.ic_e_undo, "Reset all") { replaceState(EditState(), "Reset all"); dialog?.dismiss() })
        col.addView(android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(edits) })
        val more = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        more.addView(Sheets.pill(this, R.drawable.ic_e_star, "Save as filter") { dialog?.dismiss(); looksPanel.saveAsFilter() })
        more.addView(View(this), LinearLayout.LayoutParams(dp(8), 1))
        more.addView(Sheets.pill(this, R.drawable.ic_e_looks, "Save as preset") { dialog?.dismiss(); showCategory(3); looksPanel.openPresets() })
        col.addView(more)
        dialog = Sheets.dialog(this, col)
        dialog.show()
    }

    internal fun pickGroups(title: String, onPick: (Set<Group>) -> Unit) {
        val groups = Group.values()
        val checked = BooleanArray(groups.size) { true }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setMultiChoiceItems(groups.map { it.label }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("OK") { _, _ -> onPick(groups.filterIndexed { i, _ -> checked[i] }.toSet()) }
            .show()
    }

    // ---------- Info ----------
    private fun showInfo() {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(Sheets.title(this, "Info"))
        val lines = ArrayList<Pair<String, String>>()
        lines.add("File" to displayName)
        if (fullW > 0) lines.add("Size" to "$fullW × $fullH  (${String.format("%.1f", fullW * fullH / 1e6)} MP)")
        try {
            contentResolver.openInputStream(uri)?.use { ins ->
                val ex = ExifInterface(ins)
                fun add(label: String, tag: String, fmt: (String) -> String = { it }) {
                    ex.getAttribute(tag)?.takeIf { it.isNotBlank() }?.let { lines.add(label to fmt(it)) }
                }
                add("Camera", ExifInterface.TAG_MODEL)
                add("Make", ExifInterface.TAG_MAKE)
                add("Lens", ExifInterface.TAG_LENS_MODEL)
                add("ISO", ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
                add("Shutter", ExifInterface.TAG_EXPOSURE_TIME) { v ->
                    v.toDoubleOrNull()?.let { if (it < 1) "1/${(1 / it).toInt()} s" else "$it s" } ?: v
                }
                add("Aperture", ExifInterface.TAG_F_NUMBER) { "f/$it" }
                add("Focal length", ExifInterface.TAG_FOCAL_LENGTH) { v ->
                    val p = v.split('/'); if (p.size == 2) "${(p[0].toDouble() / p[1].toDouble()).toInt()} mm" else "$v mm"
                }
                add("35mm equivalent", ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM) { "$it mm" }
                add("Taken", ExifInterface.TAG_DATETIME_ORIGINAL)
                add("Software", ExifInterface.TAG_SOFTWARE)
                ex.latLong?.let { lines.add("Location" to String.format("%.5f, %.5f", it[0], it[1])) }
            }
        } catch (e: Exception) {
            lines.add("Metadata" to "Not readable")
        }
        lines.add("Edits" to if (state.isIdentity) "None" else "Non-destructive, original untouched")
        for ((k, v) in lines) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; minimumHeight = dp(34) }
            row.addView(Sheets.body(this, k), LinearLayout.LayoutParams(dp(130), ViewGroup.LayoutParams.WRAP_CONTENT))
            row.addView(Sheets.body(this, v, MatteTokens.CONTENT_ALPHA).apply { setTextIsSelectable(true) },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            col.addView(row)
        }
        Sheets.dialog(this, col).show()
    }

    internal fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    @Suppress("unused")
    private fun tint(v: android.widget.ImageView, c: Int) { v.imageTintList = ColorStateList.valueOf(c) }
}
