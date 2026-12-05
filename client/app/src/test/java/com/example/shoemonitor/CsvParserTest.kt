package com.example.shoemonitor

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class CsvParserTest {

    private fun packetRows(number: Int, receivedAt: LocalDateTime): List<String> {
        val samples = List(ShoeProtocol.SAMPLES_PER_PACKET) {
            SensorSample(pressure = listOf(1, 2, 3), accelerationG = listOf(0f, 1f, -0.5f))
        }
        return CsvFormatter.format(SensorPacket('R', number, samples), receivedAt).trimEnd().lines()
    }

    private val start = LocalDateTime.of(2026, 12, 5, 14, 0, 0)

    @Test
    fun readsBackTheRecordedFileAndMarksLostPackets() {
        val lines = listOf(CsvFormatter.HEADER.trim()) +
            packetRows(255, start) +
            packetRows(1, start.plusNanos(200_000_000)) +
            "2026-12-05 14:00:00.3" // cut off last row

        val recording = CsvParser.parse(lines.asSequence())

        assertEquals(20, recording.rows.size)
        assertEquals(2, recording.packetCount)
        assertEquals(1, recording.lostPackets)
        assertEquals(1, recording.invalidRows)
        assertEquals(30, recording.samples.size)
        assertEquals(10, recording.samples.count { it == null })
        assertEquals(listOf(0f, 1f, -0.5f), recording.samples.last()!!.accelerationG)
    }

    @Test
    fun showsLongOutageAsGapMeasuredByTime() {
        val lines = listOf(CsvFormatter.HEADER.trim()) +
            packetRows(3, start) +
            packetRows(4, start.plusSeconds(5))

        val recording = CsvParser.parse(lines.asSequence())

        assertEquals(500, recording.samples.count { it == null })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsForeignFile() {
        CsvParser.parse(sequenceOf("name,value", "a,1"))
    }
}
