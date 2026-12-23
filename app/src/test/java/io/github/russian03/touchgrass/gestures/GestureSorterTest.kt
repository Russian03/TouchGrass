package io.github.russian03.touchgrass.gestures

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GestureSorterTest {

    private val sorter = GestureSorter(startX = 500f, startY = 1000f, slopPx = 20f)

    private val zones =
        PassZones(width = 1000, height = 2000, sidePx = 80, topPx = 100, bottomPx = 120, keyboardTop = null)

    @Test
    fun `lifting without moving is a tap`() {
        assertThat(sorter.move(505f, 1008f)).isEqualTo(Verdict.WAIT)
        assertThat(sorter.up()).isEqualTo(Verdict.TAP)
    }

    @Test
    fun `a vertical swipe goes through to the app`() {
        assertThat(sorter.move(505f, 940f)).isEqualTo(Verdict.PASS)
    }

    @Test
    fun `a horizontal swipe is blocked`() {
        assertThat(sorter.move(440f, 1005f)).isEqualTo(Verdict.BLOCK)
        assertThat(sorter.up()).isEqualTo(Verdict.BLOCK)
    }

    @Test
    fun `a perfect diagonal is blocked`() {
        assertThat(sorter.move(540f, 1040f)).isEqualTo(Verdict.BLOCK)
    }

    @Test
    fun `a slanted swipe that is more vertical than horizontal goes through`() {
        assertThat(sorter.move(480f, 975f)).isEqualTo(Verdict.PASS)
    }

    @Test
    fun `the first decision stands even if the finger turns`() {
        sorter.move(440f, 1000f)

        assertThat(sorter.move(440f, 1600f)).isEqualTo(Verdict.BLOCK)
    }

    @Test
    fun `holding still goes through so long press works`() {
        assertThat(sorter.hold()).isEqualTo(Verdict.PASS)
    }

    @Test
    fun `holding is swallowed when long presses are blocked`() {
        val search = GestureSorter(startX = 500f, startY = 1000f, slopPx = 20f, blockHold = true)

        assertThat(search.hold()).isEqualTo(Verdict.BLOCK)
        assertThat(search.up()).isEqualTo(Verdict.BLOCK)
    }

    @Test
    fun `sideways swipes pass when they are not blocked`() {
        val search = GestureSorter(startX = 500f, startY = 1000f, slopPx = 20f, blockSideways = false)

        assertThat(search.move(440f, 1005f)).isEqualTo(Verdict.PASS)
    }

    @Test
    fun `holding after a blocked swipe does not release it`() {
        sorter.move(440f, 1000f)

        assertThat(sorter.hold()).isEqualTo(Verdict.BLOCK)
    }

    @Test
    fun `touches from the top and bottom edges are left to the system`() {
        assertThat(zones.contains(500f, 50f)).isTrue()
        assertThat(zones.contains(500f, 1950f)).isTrue()
        assertThat(zones.contains(500f, 900f)).isFalse()
    }

    @Test
    fun `the sides are always looked at so the back swipe can be swallowed`() {
        assertThat(zones.contains(10f, 900f)).isFalse()
        assertThat(zones.contains(990f, 900f)).isFalse()
        assertThat(zones.inSide(10f)).isTrue()
        assertThat(zones.inSide(990f)).isTrue()
        assertThat(zones.inSide(500f)).isFalse()
    }

    @Test
    fun `a swipe that starts at a side and goes inwards is blocked`() {
        val fromEdge = GestureSorter(startX = 10f, startY = 900f, slopPx = 20f)

        assertThat(fromEdge.move(70f, 905f)).isEqualTo(Verdict.BLOCK)
    }

    @Test
    fun `a swipe that goes up along a side goes through`() {
        val fromEdge = GestureSorter(startX = 10f, startY = 900f, slopPx = 20f)

        assertThat(fromEdge.move(14f, 800f)).isEqualTo(Verdict.PASS)
    }

    @Test
    fun `without a back gesture there is no side to look at`() {
        val buttons = zones.copy(sidePx = 0)

        assertThat(buttons.inSide(0f)).isFalse()
        assertThat(buttons.inSide(999f)).isFalse()
    }

    @Test
    fun `touches on the keyboard go straight through`() {
        val typing = zones.copy(keyboardTop = 1200)

        assertThat(typing.contains(500f, 1300f)).isTrue()
        assertThat(typing.contains(500f, 1100f)).isFalse()
    }

    @Test
    fun `the sides over the keyboard are still looked at`() {
        val typing = zones.copy(keyboardTop = 1200)

        assertThat(typing.contains(10f, 1300f)).isFalse()
        assertThat(typing.contains(990f, 1300f)).isFalse()
    }
}
