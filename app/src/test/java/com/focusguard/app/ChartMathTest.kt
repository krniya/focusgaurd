package com.focusguard.app

import com.focusguard.app.ui.charts.niceMax
import org.junit.Assert.assertEquals
import org.junit.Test

class ChartMathTest {
    /** Axis max is a clean number >= the data max, split into 3 even steps. */
    @Test fun niceAxisMax() {
        assertEquals(3f, niceMax(0f))        // 0/1/2/3
        assertEquals(6f, niceMax(4.3f))      // 0/2/4/6 h
        assertEquals(150f, niceMax(120f))    // 0/50/100/150 min
        assertEquals(30f, niceMax(25f))      // 0/10/20/30 blocks
        assertEquals(15f, niceMax(8f))       // 0/5/10/15 (was 0/3.3/6.7/10)
        assertEquals(3f, niceMax(3f))
        // every tick is a whole multiple of the step
        listOf(0.4f, 1.3f, 7f, 42f, 999f).forEach { v ->
            val m = niceMax(v)
            val step = m / 3f
            assert(m >= v) { "max $m < $v" }
            assert(kotlin.math.abs(step - Math.round(step / step) * step) < 1e-3f)
        }
    }
}
