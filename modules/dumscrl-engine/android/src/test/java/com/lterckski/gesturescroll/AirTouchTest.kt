package com.lterckski.gesturescroll

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AirTouchTest {
    private fun follow(ys: List<Float>, a: AirTouch = AirTouch()) = ys.mapIndexed { i, y -> a.feed(i * 40L, 300f, y, 100f, true)!!.dy }

    @Test fun followsTheFingerBothWaysAndStopsWithIt() {
        val up = follow(List(20) { 500f - it * 10 } + List(10) { 310f })
        assertTrue(up.sum() < -0.55f && up.sum() > -0.68f) // 1.9 palms at 0.35, less the leash
        assertEquals(0f, up.takeLast(5).sum(), 0.002f)
        assertTrue(follow(List(20) { 300f + it * 10 }).sum() > 0.55f)
    }

    @Test fun tremblingDoesNotMoveThePage() {
        assertEquals(0f, follow(List(50) { 500f + if (it % 2 == 0) 2f else -2f }).sumOf { abs(it).toDouble() }.toFloat(), 0.0001f)
    }

    @Test fun usersLeftIsScreenLeft() {
        val a = AirTouch(); a.feed(0, 300f, 500f, 100f, true)
        assertTrue((1..10).map { a.feed(it * 40L, 300f + it * 10, 500f, 100f, true)!!.dx }.sum() < 0)
    }

    @Test fun foldingLetsGoAndRaisingElsewhereDoesNotJump() {
        val a = AirTouch(); a.feed(0, 300f, 500f, 100f, true)
        assertEquals(null, a.feed(40, 300f, 520f, 100f, false)) // one misread frame
        assertEquals(false, a.feed(200, 300f, 520f, 100f, false)!!.down)
        assertEquals(0f, a.feed(240, 300f, 900f, 100f, true)!!.dy, 0f)
    }

    /** Runs the planner and checks the chain is one Android accepts; returns the net movement of the page. */
    private fun run(p: TouchPlanner, steps: Int, input: (Int) -> Unit = {}): List<TouchPlanner.Stroke> {
        val out = ArrayList<TouchPlanner.Stroke>(); var now = 0L
        repeat(steps) { i -> input(i); p.next(now)?.let { s ->
            val before = out.lastOrNull()
            if (before == null || !before.continues) assertTrue(s.first) else { assertTrue(!s.first); assertEquals(before.x2, s.x1); assertEquals(before.y2, s.y1) }
            assertTrue(s.y2 in 0..2340 && s.x2 in 0..1080)
            if (!s.continues) assertTrue("lets go while moving", s.x1 == s.x2 && s.y1 == s.y2)
            out.add(s); now += s.ms } ?: run { now += 40 } }
        return out
    }
    private fun scrolled(s: List<TouchPlanner.Stroke>) = s.filter { !it.first }.sumOf { it.y2 - it.y1 }

    @Test fun longMovementTakesNewHoldsWithoutLosingAny() {
        val p = TouchPlanner(1080f, 2340f, 24f)
        val s = run(p, 200) { if (it < 100) p.move(0f, -50f, true) }
        assertEquals(-5000f, scrolled(s).toFloat(), 3f)
        assertTrue(s.count { it.first } > 2)
        assertTrue(!s.last().continues) // still for a while: let go
    }

    @Test fun reversingGoesBack() {
        val p = TouchPlanner(1080f, 2340f, 24f)
        assertEquals(0f, scrolled(run(p, 60) { if (it < 10) p.move(0f, -40f, true) else if (it < 20) p.move(0f, 40f, true) }).toFloat(), 3f)
    }

    @Test fun droppingTheHandLetsGoAndEnds() {
        val p = TouchPlanner(1080f, 2340f, 24f)
        val s = run(p, 40) { if (it < 5) p.move(0f, -40f, true) else p.move(0f, 0f, false) }
        assertTrue(!s.last().continues); assertEquals(1, s.count { it.first })
    }

    @Test fun steadyScrollingKeepsItsSpeedAndStops() {
        val p = TouchPlanner(1080f, 2340f, 24f); p.autoSpeed = 187f
        val s = run(p, 300)
        val seconds = s.sumOf { it.ms } / 1000f
        assertEquals(-187f, scrolled(s) / seconds, 15f)
        p.autoSpeed = 0f
        val end = generateSequence { p.next(1_000_000) }.take(10).toList()
        assertTrue(end.size < 5 && !end.last().continues)
    }

    @Test fun sidewaysMovementSwipesSideways() {
        val p = TouchPlanner(1080f, 2340f, 24f)
        val s = run(p, 12) { if (it < 8) p.move(-60f, 5f, true) }
        assertTrue(s.all { it.y1 == it.y2 } && s.sumOf { it.x2 - it.x1 } < -300)
    }
}
