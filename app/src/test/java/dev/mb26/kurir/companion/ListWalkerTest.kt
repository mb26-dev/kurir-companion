package dev.mb26.kurir.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A list of [n] cards, 3.5 visible at a time, half a screen per swipe, followed by recommendations. */
private class FakeList(val n: Int, val feed: Boolean = true, val backToTop: Boolean = false) : ListScreen<String> {
    var top = 0.0
    var swipes = 0
    var opens = 1
    private val view = 3.5
    private fun maxTop() = if (feed) 100.0 else maxOf(0.0, n - view)

    override fun cards(allowCut: Boolean): List<String> =
        (0 until n).filter { it >= top && (it + 1 <= top + view || (allowCut && it < top + view)) }.map { "order $it" }
    override fun endVisible() = feed && n < top + view
    override fun scroll(): Boolean {
        val next = minOf(top + 1.7, maxTop())
        if (next == top) return false
        top = next
        swipes++
        return true
    }
    override fun reopen(): Boolean { top = 0.0; opens++; return true }
}

class ListWalkerTest {
    private fun run(list: FakeList, result: (String) -> CardResult = { CardResult.BACK_ON_LIST }): Pair<List<String>, ListWalker<String>> {
        val seen = ArrayList<String>()
        val w = ListWalker(list, { it })
        w.walk({ false }) { seen.add(it); if (list.backToTop) list.top = 0.0; result(it) }
        return seen to w
    }

    @Test fun everyOrderOnceInOnePass() {
        val list = FakeList(7)
        val (seen, w) = run(list)
        assertEquals((0 until 7).map { "order $it" }, seen)
        assertTrue("swipes ${list.swipes}", list.swipes <= 3)
        assertEquals(1, list.opens)
        assertTrue(w.complete)
    }

    @Test fun noScrollIntoTheRecommendations() {
        val list = FakeList(2)
        run(list)
        assertEquals(0, list.swipes)
    }

    @Test fun lastCardOfAListWithoutRecommendations() {
        assertEquals(5, run(FakeList(5, feed = false)).first.size)
    }

    @Test fun listThatJumpsToTheTopAfterAnOrder() {
        val (seen, w) = run(FakeList(5, backToTop = true))
        assertEquals(5, seen.size)
        assertTrue(w.scrolls <= 12)
    }

    @Test fun lostListIsReopenedOnlyOnce() {
        val list = FakeList(6)
        val (seen, w) = run(list) { CardResult.LIST_LOST }
        assertEquals(2, seen.size)
        assertEquals(2, list.opens)
        assertFalse(w.complete)
    }

    @Test fun stopsAfterTwoScreensOfDeliveredOrders() {
        // Lazada: 5 open orders on top (one delivered among them), then a long history without an end.
        val list = FakeList(40, feed = false)
        val open = setOf("order 0", "order 1", "order 2", "order 4")
        val w = ListWalker(list, { it }, isOpen = { it in open }, maxFinished = { 2 })
        val seen = ArrayList<String>()
        w.walk({ false }) { seen.add(it); CardResult.NOT_OPENED }
        assertTrue(seen.containsAll(open))
        assertTrue("swipes ${list.swipes}", list.swipes <= 4)
    }

    @Test fun keepsLookingPastDeliveredOrdersWhileOneIsMissing() {
        // Lazada, 27 Dec 2026: the lamp socket stands below several delivered orders.
        val list = FakeList(40, feed = false)
        val open = setOf("order 0", "order 1", "order 9")
        val seen = ArrayList<String>()
        val w = ListWalker(list, { it }, isOpen = { it in open }, maxFinished = { if (seen.containsAll(open)) 2 else 5 })
        w.walk({ false }) { seen.add(it); CardResult.NOT_OPENED }
        assertTrue(seen.containsAll(open))
        assertTrue("swipes ${list.swipes}", list.swipes <= 9)
    }

    @Test fun stopsWhenAllWantedOrdersAreSeen() {
        val list = FakeList(7)
        ListWalker(list, { it }).walk({ true }) { CardResult.NOT_OPENED }
        assertEquals(0, list.swipes)
    }
}
