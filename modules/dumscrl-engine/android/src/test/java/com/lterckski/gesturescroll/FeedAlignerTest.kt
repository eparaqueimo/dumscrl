package com.lterckski.gesturescroll

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FeedAlignerTest {
    private val top = 100f; private val bottom = 2340f; private val bar = 2070f

    /** A feed of posts (height, gap above). Shows only what a phone would: boxes cut to the list. error: drags land a bit off. */
    private class Feed(val posts: List<Pair<Float, Float>>, var scroll: Float = 0f, val error: Float = 0f) {
        fun at(i: Int): Box { var y = 100f - scroll; for (k in 0..i) { y += posts[k].second; if (k < i) y += posts[k].first }; return Box(y, y + posts[i].first) }
        fun visible() = posts.indices.map(::at).filter { it.bottom > 104f && it.top < 2336f }.map { Box(maxOf(it.top, 100f), minOf(it.bottom, 2340f)) }
        fun go(dir: Int): Int {
            val a = FeedAligner(100f, 2340f, 100f, 2070f, 1080f, dir)
            repeat(8) { n -> val m = a.step(visible()) ?: return n; scroll = maxOf(0f, scroll + m + if (m > 0) error else -error) }
            return 8
        }
    }
    private fun check(f: Feed, i: Int) {
        val b = f.at(i); val h = b.bottom - b.top; val size = bar - top
        val off = if (h >= size) minOf(abs(b.top - top), abs(b.bottom - bar)) else abs((b.top + b.bottom) / 2 - (top + bar) / 2)
        assertTrue("post $i ends at $b, off by $off", off <= 30)
    }

    @Test fun everyPostInTurnEndsUpCentredBothWays() {
        // Square, 4:5, 9:16, landscape and one taller than the screen, with captions of different lengths between.
        val posts = listOf(1350f to 528f, 1080f to 400f, 1920f to 300f, 608f to 500f, 1350f to 900f, 2300f to 350f, 1350f to 300f, 1080f to 1400f, 1350f to 300f, 1350f to 2500f)
        for (error in listOf(0f, 8f, -8f)) {
            val f = Feed(posts, error = error)
            for (i in posts.indices) { val n = f.go(+1); check(f, i); assertTrue("took $n", n < 8) }
            for (i in posts.indices.reversed().drop(1)) { val n = f.go(-1); check(f, i); assertTrue("took $n", n < 8) }
        }
    }

    @Test fun aPostThatHasNotReachedTheMiddleComesFirst() {
        val f = Feed(listOf(1350f to 528f, 1350f to 400f)); f.go(+1); check(f, 0)
    }
}
