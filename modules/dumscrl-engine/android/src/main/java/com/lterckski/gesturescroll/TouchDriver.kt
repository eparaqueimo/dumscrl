package com.lterckski.gesturescroll

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import android.os.SystemClock
import android.view.ViewConfiguration

/** Performs a TouchPlanner's strokes one after another as a single touch. Main thread only. */
class TouchDriver(private val service: AccessibilityService, private val onStopped: () -> Unit) {
    private val m = service.resources.displayMetrics
    private val planner = TouchPlanner(m.widthPixels.toFloat(), m.heightPixels.toFloat(), ViewConfiguration.get(service).scaledTouchSlop.toFloat())
    private var last: StrokeDescription? = null
    private var busy = false
    private var run = 0 // callbacks of a dropped chain are ignored

    val auto get() = planner.autoSpeed > 0

    fun move(dx: Float, dy: Float, down: Boolean) { planner.move(dx * m.heightPixels, dy * m.heightPixels, down); pump() }

    /** speed: screen heights a second; 0 stops, letting go gently. */
    fun setAuto(speed: Float) {
        if (speed > 0) planner.move(0f, 0f, false)
        planner.autoSpeed = speed * m.heightPixels
        pump()
    }

    /** Drops the touch at once; the next gesture the service performs replaces it. */
    fun cancel() { run++; busy = false; last = null; planner.reset() }

    private fun pump() {
        if (busy) return
        val s = planner.next(SystemClock.uptimeMillis()) ?: return
        val path = Path().apply { moveTo(s.x1.toFloat(), s.y1.toFloat()); if (s.x1 != s.x2 || s.y1 != s.y2) lineTo(s.x2.toFloat(), s.y2.toFloat()) }
        val before = last
        val stroke = if (s.first || before == null) StrokeDescription(path, 0, s.ms, s.continues) else before.continueStroke(path, 0, s.ms, s.continues)
        last = if (s.continues) stroke else null
        busy = true
        val mine = run
        val sent = service.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { if (mine == run) { busy = false; pump() } }
            // A real finger on the screen, or another gesture: that wins.
            override fun onCancelled(g: GestureDescription?) { if (mine == run) { val was = auto; cancel(); if (was) onStopped() } }
        }, null)
        if (!sent) { val was = auto; cancel(); if (was) onStopped() }
    }
}
