package com.example.shoemonitor

import org.junit.Assert.assertEquals
import org.junit.Test

class SprainModelTest {

    @Test
    fun bothModelsDescribeTheSameLoadAndThreshold() {
        val load = LoadResult(a1 = 1000, a2 = 400)

        assertEquals(60f, SprainModel.OUTER_EDGE.value(load), 0.001f)
        assertEquals(0.4f, SprainModel.TOE_RATIO.value(load), 0.001f)
        assertEquals("≥ 60 %", SprainModel.OUTER_EDGE.formatThreshold(60))
        assertEquals("≤ " + "%.2f".format(0.4f), SprainModel.TOE_RATIO.formatThreshold(60))
    }
}
