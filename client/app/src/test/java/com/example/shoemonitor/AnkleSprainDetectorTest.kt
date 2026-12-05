package com.example.shoemonitor

import org.junit.Assert.assertEquals
import org.junit.Test

class AnkleSprainDetectorTest {

    private fun packet(number: Int, vararg values: Pair<Int, Int>) = SensorPacket(
        side = 'R',
        number = number,
        samples = values.map { (s1, s2) ->
            SensorSample(pressure = listOf(s1, s2, 0), accelerationG = listOf(0f, 0f, 1f))
        },
    )

    @Test
    fun sumsBothSensorsUntilTheLastMaximumOfS1() {
        val detector = AnkleSprainDetector()

        val results = detector.process(
            packet(
                0,
                0 to 0,
                500 to 100, 1000 to 200, // first maximum
                800 to 100, 990 to 100, // dip and the last maximum
                700 to 900, 300 to 900, 0 to 0, // decrease
            )
        )

        assertEquals(listOf(LoadResult(a1 = 3290, a2 = 500)), results)
        assertEquals(84.8f, results.single().outerEdgePercent, 0.1f)
    }

    @Test
    fun continuesTheRiseInTheNextPacket() {
        val detector = AnkleSprainDetector()

        assertEquals(emptyList<LoadResult>(), detector.process(packet(255, 0 to 0, 600 to 300)))
        val results = detector.process(packet(0, 1000 to 700, 100 to 0))

        assertEquals(listOf(LoadResult(a1 = 1600, a2 = 1000)), results)
    }

    @Test
    fun ignoresNoiseAndLoadsWithLostSamples() {
        val detector = AnkleSprainDetector()

        // Too small to be a load
        assertEquals(emptyList<LoadResult>(), detector.process(packet(0, 0 to 0, 200 to 0, 0 to 0)))
        // The packet in the middle of the load is lost
        detector.process(packet(1, 600 to 0))
        assertEquals(emptyList<LoadResult>(), detector.process(packet(3, 1000 to 0, 0 to 0)))
        // Works again after an unload
        assertEquals(1, detector.process(packet(4, 800 to 0, 0 to 0)).size)
    }
}
