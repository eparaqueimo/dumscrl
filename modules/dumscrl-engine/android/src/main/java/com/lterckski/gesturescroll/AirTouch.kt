package com.lterckski.gesturescroll

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Air touch: the raised index finger is a finger on the glass. Turns its position in the camera picture into
 * movement on the screen, in screen heights. Raise the finger = touch; fold it or drop the hand = let go.
 */
class AirTouch(
    /** Screen heights moved per palm-length of finger movement. */
    @Volatile var gain: Float = 0.35f,
    private val leash: Float = 0.04f, // palms the finger can tremble without moving anything
    private val gapMs: Long = 150, // a frame or two without a hand isn't letting go
) {
    class Move(val dx: Float, val dy: Float, val down: Boolean)

    private var palm = 0f
    private var fx = 0f; private var fy = 0f // smoothed fingertip
    private var ax = 0f; private var ay = 0f // what the screen has followed so far
    private var lastAt = -1L
    private var down = false

    /** x, y: fingertip in image pixels (not mirrored: the user's left is larger x). pointing: index up, rest folded. */
    fun feed(t: Long, x: Float, y: Float, palmPx: Float, pointing: Boolean): Move? {
        if (!pointing) return lost(t)
        val dt = t - lastAt
        if (!down) {
            down = true; palm = palmPx; fx = x; fy = y; ax = x; ay = y; lastAt = t
            return Move(0f, 0f, true)
        }
        lastAt = t
        palm += (palmPx - palm) * 0.15f
        // Smooth hard when slow (trembling shows), hardly at all when fast (lag shows).
        val speed = hypot(x - fx, y - fy) / palm * 1000 / dt.coerceAtLeast(1)
        val a = (0.35f + speed * 0.12f).coerceAtMost(0.9f)
        fx += (x - fx) * a; fy += (y - fy) * a
        val slack = leash * palm
        val far = hypot(fx - ax, fy - ay)
        if (far <= slack) return Move(0f, 0f, true)
        val k = (far - slack) / far
        val mx = (fx - ax) * k; val my = (fy - ay) * k
        ax += mx; ay += my
        return Move(-mx / palm * gain, my / palm * gain, true)
    }

    fun lost(t: Long): Move? {
        if (!down || t - lastAt < gapMs) return null
        down = false
        return Move(0f, 0f, false)
    }
}

/**
 * Turns wanted movement into a chain of short strokes of one continuous touch. When the touch reaches the end of
 * the screen it lets go without speed (so nothing keeps gliding) and takes hold again at the other side.
 */
class TouchPlanner(private val w: Float, private val h: Float, private val slop: Float) {
    /** One stroke, whole pixels (a continued stroke has to start exactly where the last one ended). */
    data class Stroke(val x1: Int, val y1: Int, val x2: Int, val y2: Int, val ms: Long, val continues: Boolean, val first: Boolean)

    private var x = 0; private var y = 0
    private var px = 0f; private var py = 0f // movement asked for, not made yet
    private var touching = false
    private var vertical = true
    private var idleSince = -1L
    private var held = false // the finger in the air is still raised
    /** Steady scrolling, pixels a second (the content moves up); 0 = off. */
    var autoSpeed = 0f

    fun move(dx: Float, dy: Float, down: Boolean) {
        held = down
        px += dx; py += dy
        if (!down && !touching) { px = 0f; py = 0f }
    }

    fun reset() { px = 0f; py = 0f; touching = false; held = false; autoSpeed = 0f; idleSince = -1 }

    /** The next stroke, or null when there's nothing to do. */
    fun next(now: Long): Stroke? {
        val ms = if (autoSpeed > 0) AUTO_MS else MOVE_MS
        if (autoSpeed > 0) { px = 0f; py -= autoSpeed * ms / 1000 }
        if (!touching) {
            val enough = if (autoSpeed > 0) 1f else h * 0.012f
            if (maxOf(abs(px), abs(py)) < enough) return null
            vertical = autoSpeed > 0 || abs(px) < abs(py) * 1.5f
            if (vertical) px = 0f else py = 0f
            val back = if (vertical) py < 0 else px < 0
            x = (if (vertical) w * 0.5f else w * (if (back) RIGHT else LEFT)).toInt()
            y = (if (vertical) h * (if (back) BOTTOM else TOP) else h * 0.42f).toInt()
            touching = true; idleSince = -1
            // An app ignores the first few pixels of a drag, so those come on top. Quick, or it reads as a long press.
            val s = (if (back) -slop else slop).toInt()
            return stroke(if (vertical) x else x + s, if (vertical) y + s else y, 30, true, true)
        }
        if (vertical) px = 0f else py = 0f
        val want = if (vertical) py else px
        val pos = if (vertical) y else x
        val lo = if (vertical) h * TOP - slop else w * LEFT - slop
        val hi = if (vertical) h * BOTTOM + slop else w * RIGHT + slop
        val to = (pos + want).coerceIn(lo, hi).toInt()
        val made = to - pos
        if (made == 0) {
            if (idleSince < 0) idleSince = now
            val atEdge = abs(want) >= 1
            if (atEdge || (!held && autoSpeed <= 0) || now - idleSince > IDLE_MS) {
                touching = false
                if (!held && autoSpeed <= 0) { px = 0f; py = 0f }
                return stroke(x, y, 90, false, false) // hold still, then let go: no glide
            }
            return stroke(x, y, MOVE_MS, true, false)
        }
        idleSince = -1
        if (vertical) py -= made else px -= made
        return stroke(if (vertical) x else to, if (vertical) to else y, ms, true, false)
    }

    private fun stroke(tx: Int, ty: Int, ms: Long, continues: Boolean, first: Boolean): Stroke {
        val s = Stroke(x, y, tx, ty, ms, continues, first)
        x = tx; y = ty
        return s
    }

    private companion object {
        const val MOVE_MS = 40L; const val AUTO_MS = 120L; const val IDLE_MS = 400L
        const val TOP = 0.22f; const val BOTTOM = 0.78f; const val LEFT = 0.15f; const val RIGHT = 0.85f
    }
}
