package com.lterckski.gesturescroll

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.provider.Settings
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import kotlin.math.abs

/** Turns detected gestures into swipes, taps and app switches. Same process as GestureService. */
class GestureAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: GestureAccessibilityService? = null
            private set

        /** Facebook, Instagram, TikTok (two package names depending on region). */
        private val APPS = listOf("com.facebook.katana", "com.instagram.android", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill")

        /** Parts of Instagram's names for a post's photo, video or carousel. If none match, large pictures are used. */
        private val MEDIA_IDS = listOf("media_group", "row_feed_photo_imageview", "zoomable_view_container", "carousel_image", "carousel_video", "video_container")

        fun isEnabled(c: Context) =
            Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
                ?.contains("${c.packageName}/${GestureAccessibilityService::class.java.name}") == true
    }

    private var currentPackage: String? = null

    private val handler = Handler(Looper.getMainLooper())
    private var touch: TouchDriver? = null
    private var aligning = 0 // a newer action drops an unfinished alignment

    override fun onServiceConnected() { instance = this; touch = TouchDriver(this) { GestureService.autoScrollStopped() } }
    override fun onUnbind(intent: Intent?): Boolean { stopTouch(); touch = null; instance = null; return super.onUnbind(intent) }
    override fun onInterrupt() {}

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) event.packageName?.let {
            val pkg = it.toString()
            if (pkg != currentPackage && pkg != "com.android.systemui" && autoScrolling) stopAuto() // left the app
            currentPackage = pkg
        }
    }

    val autoScrolling get() = touch?.auto == true

    fun startAuto() { aligning++; touch?.cancel(); touch?.setAuto(GestureService.autoSpeed(this)) }
    fun stopAuto() { touch?.setAuto(0f) }
    /** Movement of the finger in the air, in screen heights. */
    fun airMove(dx: Float, dy: Float, down: Boolean) {
        if (autoScrolling) return
        if (dx != 0f || dy != 0f) aligning++
        touch?.move(dx, dy, down)
    }
    fun stopTouch() { aligning++; touch?.cancel() }

    /** Call on the main thread. */
    fun perform(g: Gesture) {
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        stopTouch()
        when (g) {
            Gesture.AUTO_SCROLL -> startAuto() // stopping it is GestureService's call
            Gesture.SWIPE_UP, Gesture.NOD -> go(+1)
            Gesture.SWIPE_DOWN -> go(-1)
            Gesture.THUMBS_UP, Gesture.DOUBLE_NOD -> doubleTap(x, m.heightPixels / 2f)
            Gesture.SWIPE_LEFT, Gesture.TILT_RIGHT -> switchApp(+1)
            Gesture.SWIPE_RIGHT, Gesture.TILT_LEFT -> switchApp(-1)
            // Carousels rarely expose scroll actions, so this usually falls back to a drawn swipe on the photo.
            // It has to pass the halfway point with some speed or the photo snaps back (it did at 36% / 450 ms).
            Gesture.PHOTO_NEXT -> if (!scrollCarousel(AccessibilityAction.ACTION_SCROLL_RIGHT, x, m.heightPixels * 0.42f))
                swipe(m.widthPixels * 0.85f, m.heightPixels * 0.42f, m.widthPixels * 0.15f, m.heightPixels * 0.42f, 220)
            Gesture.PHOTO_PREV -> if (!scrollCarousel(AccessibilityAction.ACTION_SCROLL_LEFT, x, m.heightPixels * 0.42f))
                swipe(m.widthPixels * 0.15f, m.heightPixels * 0.42f, m.widthPixels * 0.85f, m.heightPixels * 0.42f, 220)
            Gesture.TOGGLE -> {}
        }
    }

    /** What's on screen, as far as moving to the next post needs it. */
    private class Screen(val stories: Boolean, val list: Rect?, val bottomBar: Int?, val posts: List<Box>)

    /** Next (+1) or previous (-1): a story, a full-screen video, or the next feed post, centred. */
    private fun go(dir: Int) {
        val m = resources.displayMetrics
        val w = m.widthPixels.toFloat(); val h = m.heightPixels.toFloat()
        val s = look()
        Log.d("GestureScroll", "go $dir: stories=${s?.stories} list=${s?.list} bar=${s?.bottomBar} posts=${s?.posts}")
        when {
            s?.stories == true -> tap(if (dir > 0) w * 0.92f else w * 0.08f, h * 0.5f)
            s?.list == null || s.posts.isEmpty() || s.posts.any { it.bottom - it.top > h * 0.9f } ->
                swipe(w / 2, h * (if (dir > 0) 0.7f else 0.3f), w / 2, h * (if (dir > 0) 0.3f else 0.7f))
            else -> {
                val bottom = minOf(s.list.bottom, s.bottomBar ?: s.list.bottom)
                align(FeedAligner(s.list.top.toFloat(), s.list.bottom.toFloat(), s.list.top.toFloat(), bottom.toFloat(), s.list.width().toFloat(), dir), s, ++aligning, 8)
            }
        }
    }

    private fun align(a: FeedAligner, s: Screen, id: Int, left: Int) {
        if (id != aligning || left == 0) return
        val move = a.step(s.posts) ?: return
        val list = s.list ?: return
        drag(list, move) {
            // The list needs a moment to lay out what just came into view.
            handler.postDelayed({ if (id == aligning) look()?.let { align(a, it, id, left - 1) } }, 120)
        }
    }

    private fun look(): Screen? {
        if (Build.VERSION.SDK_INT >= 33) clearCache() // positions from before the last drag are no use
        val root = rootInActiveWindow ?: return null
        val m = resources.displayMetrics
        val screen = Rect(0, 0, m.widthPixels, m.heightPixels)
        var stories = false
        var list: Rect? = null
        var bar: Int? = null
        val named = ArrayList<Rect>(); val guessed = ArrayList<Rect>()
        val stack = ArrayDeque(listOf(root))
        var seen = 0
        while (stack.isNotEmpty() && seen++ < 1500) {
            val n = stack.removeLast()
            if (!n.isVisibleToUser) continue
            val r = Rect().also(n::getBoundsInScreen)
            if (!r.intersect(screen)) continue
            val id = n.viewIdResourceName?.substringAfter("id/").orEmpty()
            val cls = n.className?.toString().orEmpty()
            val wide = r.width() >= screen.width() * 0.9f
            if (id.startsWith("reel_viewer")) stories = true
            if (id == "tab_bar") bar = r.top
            // Stories and carousels are lists too, but the feed is the biggest.
            if (n.isScrollable && wide && (cls.endsWith("RecyclerView") || cls.endsWith("ListView")) &&
                r.height() > screen.height() / 2 && r.height() > (list?.height() ?: 0)) list = r
            if (wide && r.height() > 4) {
                if (MEDIA_IDS.any { it in id }) named.add(r)
                else if ((n.childCount == 0 || cls.endsWith("ImageView")) && r.height() > r.width() * 0.4f) guessed.add(r)
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let(stack::addLast)
        }
        // One box per post: the media sits in several nested views.
        val posts = ArrayList<Rect>()
        for (r in named.ifEmpty { guessed }.sortedByDescending { it.height() }) if (posts.none { Rect.intersects(it, r) }) posts.add(r)
        return Screen(stories, list, bar, posts.map { Box(it.top.toFloat(), it.bottom.toFloat()) })
    }

    /** Moves the list's content up by `move` pixels (down if negative) and stops dead: no glide. */
    private fun drag(list: Rect, move: Float, then: () -> Unit) {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        val by = -(move + if (move > 0) slop else -slop)
        val middle = list.exactCenterY()
        val x = list.exactCenterX().toInt().toFloat()
        val from = (middle - by / 2).toInt().toFloat(); val to = (middle + by / 2).toInt().toFloat()
        val go = GestureDescription.StrokeDescription(Path().apply { moveTo(x, from); lineTo(x, to) }, 0, (120 + abs(move) / 5).toLong(), true)
        val hold = go.continueStroke(Path().apply { moveTo(x, to) }, 0, 90, false)
        dispatchGesture(GestureDescription.Builder().addStroke(go).build(), object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) {
                dispatchGesture(GestureDescription.Builder().addStroke(hold).build(), object : GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription?) = then()
                }, null)
            }
        }, null)
    }

    private fun tap(x: Float, y: Float) {
        val dot = Path().apply { moveTo(x, y) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(dot, 0, 40)).build(), null, null)
    }

    /**
     * Scrolls the innermost horizontally scrollable view under (x, y), e.g. a photo carousel,
     * instead of the page pager around it. Returns false when there is none.
     */
    private fun scrollCarousel(action: AccessibilityAction, x: Float, y: Float): Boolean {
        val root = rootInActiveWindow ?: return false
        var best: AccessibilityNodeInfo? = null
        var bestArea = Long.MAX_VALUE
        val bounds = Rect()
        val stack = ArrayDeque(listOf(root))
        while (stack.isNotEmpty()) {
            val n = stack.removeLast()
            n.getBoundsInScreen(bounds)
            if (!bounds.contains(x.toInt(), y.toInt())) continue
            val area = bounds.width().toLong() * bounds.height()
            if (action in n.actionList && area < bestArea) { best = n; bestArea = area }
            for (i in 0 until n.childCount) n.getChild(i)?.let(stack::addLast)
        }
        val done = best?.performAction(action.id) == true
        Log.d("GestureScroll", "carousel ${action.label ?: action.id}: ${best?.className ?: "none found"}, scrolled=$done")
        return done
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long = 250) {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(), null, null)
    }

    private fun doubleTap(x: Float, y: Float) {
        val dot = Path().apply { moveTo(x, y) }
        dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(dot, 0, 40))
                .addStroke(GestureDescription.StrokeDescription(dot, 120, 40))
                .build(), null, null
        )
    }

    private fun switchApp(step: Int) {
        val installed = APPS.mapNotNull { pkg -> packageManager.getLaunchIntentForPackage(pkg) }
        if (installed.isEmpty()) return
        val i = installed.indexOfFirst { it.`package` == currentPackage }
        // From any other app, "next" opens the first and "previous" the last.
        val target = installed[if (i < 0) (if (step > 0) 0 else installed.size - 1) else (i + step).mod(installed.size)]
        startActivity(target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
