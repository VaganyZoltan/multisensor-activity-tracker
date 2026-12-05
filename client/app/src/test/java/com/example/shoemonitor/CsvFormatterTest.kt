package com.example.shoemonitor

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class CsvFormatterTest {

    private val packet = SensorPacket(
        side = 'R',
        number = 7,
        samples = List(ShoeProtocol.SAMPLES_PER_PACKET) {
            SensorSample(pressure = listOf(1, 2, 3), accelerationG = listOf(0f, 1f, -0.5f))
        },
    )

    @Test
    fun writesArrivalTimeIntoEveryRowOfThePacket() {
        val receivedAt = LocalDateTime.of(2026, 12, 5, 14, 3, 9, 45_000_000)

        val rows = CsvFormatter.format(packet, receivedAt).trimEnd().lines()

        assertEquals(10, rows.size)
        assertEquals(
            List(10) { "2026-12-05 14:03:09.045,R,7,1,2,3,0.0000,1.0000,-0.5000" },
            rows,
        )
    }
}
