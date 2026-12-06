package com.example.shoemonitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime

class CsvParserTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val start = LocalDateTime.of(2026, 12, 5, 14, 0, 0)

    private fun packetRows(side: Char, number: Int, afterMs: Long): List<String> {
        val samples = List(ShoeProtocol.SAMPLES_PER_PACKET) {
            SensorSample(pressure = listOf(1, 2, 3), accelerationG = listOf(0f, 1f, -0.5f))
        }
        val receivedAt = start.plusNanos(afterMs * 1_000_000)
        return CsvFormatter.format(SensorPacket(side, number, samples), receivedAt).trimEnd().lines()
    }

    private fun file(lines: List<String>): File =
        folder.newFile().also { it.writeText(lines.joinToString("\n") + "\n") }

    private fun index(vararg packets: List<String>) =
        CsvParser.index(file(listOf(CsvFormatter.HEADER.trim()) + packets.flatMap { it }))

    @Test
    fun countsPacketsOfEachShoeSeparately() {
        val recording = index(
            packetRows('R', 255, 0),
            packetRows('L', 10, 50),
            packetRows('R', 1, 200),
            packetRows('L', 11, 150),
            listOf("2026-12-05 14:00:00.3"), // cut off last row
        )

        val right = recording.side(ShoeSide.RIGHT)
        val left = recording.side(ShoeSide.LEFT)
        assertEquals(40, recording.rowCount)
        assertEquals(1, recording.invalidRows)
        assertEquals(2, right.receivedPackets)
        assertEquals(1, right.lostPackets)
        assertEquals(2, left.receivedPackets)
        assertEquals(0, left.lostPackets)
        // The right shoe has a gap for the lost packet, the left one starts 50 ms later
        assertEquals(30, recording.length)

        val window = recording.readWindow(0, 100)
        assertEquals(10, window.sides[ShoeSide.RIGHT.ordinal].count { it == null })
        assertEquals(5, window.sides[ShoeSide.LEFT.ordinal].indexOfFirst { it != null })
        assertEquals(30, window.sides[ShoeSide.LEFT.ordinal].size)
        assertEquals(40, window.rows.size)
    }

    @Test
    fun placesPacketAfterLongOutageByItsArrivalTime() {
        val recording = index(packetRows('R', 3, 0), packetRows('R', 4, 5_000))

        assertEquals(510, recording.length)
        val window = recording.readWindow(0, 1000)
        assertEquals(490, window.sides[ShoeSide.RIGHT.ordinal].count { it == null })
    }

    @Test
    fun readsSamplesAndTextOfAWindowInTheMiddleOfALongFile() {
        // 3000 packets of the right shoe, 300 s long, which is several index points
        val rows = (0 until 3000).flatMap { packetRows('R', it % 256, it * 100L) }
        val recording = CsvParser.index(file(listOf(CsvFormatter.HEADER.trim()) + rows))

        assertEquals(30_000, recording.length)
        assertEquals(30_000, recording.rowCount)
        assertEquals(0, recording.side(ShoeSide.RIGHT).lostPackets)

        val window = recording.readWindow(12_345, 500)
        val samples = window.sides[ShoeSide.RIGHT.ordinal]
        assertEquals(500, samples.size)
        assertNull(samples.firstOrNull { it == null })
        assertEquals(listOf(1, 2, 3), samples[0]!!.pressure)
        assertEquals(-0.5f, samples[0]!!.accelerationG[2], 0.0001f)
        assertEquals(500, window.rows.size)
        // Sample 12345 belongs to packet 1234, which has the time of 123.4 s
        assertEquals("2026-12-05 14:02:03.400,R,210,1,2,3,0.0000,1.0000,-0.5000", window.rows[0])
        assertEquals(500, window.sides[ShoeSide.LEFT.ordinal].size)
        assertNull(window.sides[ShoeSide.LEFT.ordinal][0])
    }

    @Test
    fun readsTheEndOfTheRecording() {
        val rows = (0 until 300).flatMap { packetRows('R', it % 256, it * 100L) }
        val recording = CsvParser.index(file(listOf(CsvFormatter.HEADER.trim()) + rows))

        val window = recording.readWindow(2_900, 500)

        assertEquals(100, window.sides[ShoeSide.RIGHT.ordinal].size)
        assertNotNull(window.sides[ShoeSide.RIGHT.ordinal].last())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsForeignFile() {
        CsvParser.index(file(listOf("name,value", "a,1")))
    }
}
