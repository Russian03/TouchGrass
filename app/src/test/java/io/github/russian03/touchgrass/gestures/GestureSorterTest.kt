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
    fun `holding after a blocked swipe does not release it`() {
        sorter.move(440f, 1000f)

        assertThat(sorter.hold()).isEqualTo(Verdict.BLOCK)
    }

    @Test
    fun `touches from the screen edges are left to the system`() {
        assertThat(zones.contains(10f, 900f)).isTrue()
        assertThat(zones.contains(990f, 900f)).isTrue()
        assertThat(zones.contains(500f, 50f)).isTrue()
        assertThat(zones.contains(500f, 1950f)).isTrue()
        assertThat(zones.contains(500f, 900f)).isFalse()
    }

    @Test
    fun `touches on the keyboard go straight through`() {
        val typing = zones.copy(keyboardTop = 1200)

        assertThat(typing.contains(500f, 1300f)).isTrue()
        assertThat(typing.contains(500f, 1100f)).isFalse()
    }
}
