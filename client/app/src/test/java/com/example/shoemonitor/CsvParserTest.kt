package com.example.shoemonitor

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class CsvParserTest {

    private val start = LocalDateTime.of(2026, 12, 5, 14, 0, 0)

    private fun packetRows(side: Char, number: Int, afterMs: Long): List<String> {
        val samples = List(ShoeProtocol.SAMPLES_PER_PACKET) {
            SensorSample(pressure = listOf(1, 2, 3), accelerationG = listOf(0f, 1f, -0.5f))
        }
        val receivedAt = start.plusNanos(afterMs * 1_000_000)
        return CsvFormatter.format(SensorPacket(side, number, samples), receivedAt).trimEnd().lines()
    }

    private fun parse(vararg packets: List<String>) =
        CsvParser.parse((listOf(CsvFormatter.HEADER.trim()) + packets.flatMap { it }).asSequence())

    @Test
    fun countsPacketsOfEachShoeSeparately() {
        val recording = parse(
            packetRows('R', 255, 0),
            packetRows('L', 10, 50),
            packetRows('R', 1, 200),
            packetRows('L', 11, 150),
            listOf("2026-12-05 14:00:00.3"), // cut off last row
        )

        val right = recording.side(ShoeSide.RIGHT)
        val left = recording.side(ShoeSide.LEFT)
        assertEquals(40, recording.rows.size)
        assertEquals(1, recording.invalidRows)
        assertEquals(2, right.receivedPackets)
        assertEquals(1, right.lostPackets)
        assertEquals(2, left.receivedPackets)
        assertEquals(0, left.lostPackets)
        // The right shoe has a gap for the lost packet, the left one starts 50 ms later
        assertEquals(30, recording.length)
        assertEquals(10, right.samples.count { it == null })
        assertEquals(5, left.samples.indexOfFirst { it != null })
        assertEquals(recording.length, left.samples.size)
    }

    @Test
    fun placesPacketAfterLongOutageByItsArrivalTime() {
        val recording = parse(packetRows('R', 3, 0), packetRows('R', 4, 5_000))

        assertEquals(510, recording.length)
        assertEquals(490, recording.side(ShoeSide.RIGHT).samples.count { it == null })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsForeignFile() {
        CsvParser.parse(sequenceOf("name,value", "a,1"))
    }
}
