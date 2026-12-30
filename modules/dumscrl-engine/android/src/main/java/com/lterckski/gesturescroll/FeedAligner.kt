package com.lterckski.gesturescroll

import kotlin.math.abs

/** A photo or video on screen, in pixels. The system clips it to the part that shows. */
data class Box(val top: Float, val bottom: Float)

/**
 * Works out how far to drag a feed so the next (or previous) photo/video ends up in the middle of the screen.
 * One move at a time: drag, look again, correct. The true size of a half-hidden post is only known once it shows.
 *
 * clipTop..clipBottom: the feed list. viewTop..viewBottom: the part of it not covered by bars.
 * dir: +1 next, -1 previous (the same sums, upside down).
 */
class FeedAligner(clipTop: Float, clipBottom: Float, viewTop: Float, viewBottom: Float, private val width: Float, private val dir: Int) {
    private val clipEnd = if (dir > 0) clipBottom else -clipTop
    private val clipStart = if (dir > 0) clipTop else -clipBottom
    private val start = if (dir > 0) viewTop else -viewBottom
    private val end = if (dir > 0) viewBottom else -viewTop
    private val size = end - start
    private val middle = (start + end) / 2
    private val tolerance = size * 0.008f
    private val slack = size * 0.04f
    /** The wanted post starts at or after this line; NaN until the first look. */
    private var floor = Float.NaN

    /** How many pixels the content still has to move up (negative = down), or null when the post is in place. */
    fun step(boxes: List<Box>): Float? {
        val posts = boxes.map { if (dir > 0) it else Box(-it.bottom, -it.top) }.sortedBy { it.top }
        if (floor.isNaN()) {
            val current = posts.firstOrNull { it.top <= middle && it.bottom >= middle }
            floor = when {
                current == null -> middle
                // Not reached the middle yet (e.g. the first post under the stories): that one comes first.
                offset(current) > size * 0.06f -> current.top - slack
                else -> current.bottom - slack
            }
        }
        val target = posts.firstOrNull { it.top >= floor }
        val move = if (target == null) size * MAX_STEP else offset(target).coerceIn(-size * MAX_STEP, size * MAX_STEP)
        if (target != null && abs(move) <= tolerance) return null
        floor = (if (target != null) target.top - slack else floor) - move
        return move * dir
    }

    private fun offset(b: Box): Float {
        val cutOff = b.bottom >= clipEnd - 2 && b.top > clipStart + 2
        val height = if (cutOff) maxOf(b.bottom - b.top, width * 1.25f) else b.bottom - b.top // 4:5, the usual post
        return if (height >= size) b.top - start else b.top + height / 2 - middle
    }

    private companion object { const val MAX_STEP = 0.55f }
}
