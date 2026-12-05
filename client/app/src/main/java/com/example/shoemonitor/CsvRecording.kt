package com.example.shoemonitor

import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeParseException

private const val COLUMN_COUNT = 9

/** About one and a half hours of recording, larger files are cut off to protect the memory */
private const val MAX_ROWS = 500_000

/** A longer pause between two packets is an outage, which the packet counter can't measure */
private const val OUTAGE_MS = 2_000L
private const val MAX_OUTAGE_SAMPLES = 1_000

/** A CSV file written by [CsvRecorder], loaded for viewing. */
data class CsvRecording(
    /** The valid data rows as they are in the file */
    val rows: List<String>,
    /** The samples for the charts, null marks a gap */
    val samples: List<SensorSample?>,
    /** Arrival time of each element of [samples], null in the gaps */
    val times: List<LocalDateTime?>,
    val packetCount: Int,
    val lostPackets: Int,
    val invalidRows: Int,
    val isTruncated: Boolean,
)

private class CsvRow(val time: LocalDateTime, val packet: Int, val sample: SensorSample)

object CsvParser {

    /** @throws IllegalArgumentException if the file is not a recording of this app */
    fun parse(lines: Sequence<String>): CsvRecording {
        val rows = mutableListOf<String>()
        val samples = mutableListOf<SensorSample?>()
        val times = mutableListOf<LocalDateTime?>()
        var previous: CsvRow? = null
        var packetCount = 0
        var lostPackets = 0
        var invalidRows = 0
        var isTruncated = false
        var hasHeader = false

        for (line in lines) {
            if (!hasHeader) {
                require(line.removePrefix("﻿").trim() == CsvFormatter.HEADER.trim()) {
                    "A fájl nem ennek az alkalmazásnak a felvétele"
                }
                hasHeader = true
                continue
            }
            if (line.isBlank()) continue
            if (rows.size == MAX_ROWS) {
                isTruncated = true
                break
            }
            val row = parseRow(line)
            if (row == null) {
                invalidRows++
                continue
            }

            val last = previous
            if (last == null || last.packet != row.packet || last.time != row.time) {
                packetCount++
                if (last != null) {
                    val lost = (row.packet - last.packet - 1) and 0xFF
                    lostPackets += lost
                    val pause = Duration.between(last.time, row.time).toMillis()
                    val gap = if (pause > OUTAGE_MS) {
                        (pause / ShoeProtocol.SAMPLE_PERIOD_MS).coerceAtMost(MAX_OUTAGE_SAMPLES.toLong()).toInt()
                    } else {
                        lost * ShoeProtocol.SAMPLES_PER_PACKET
                    }
                    repeat(gap) {
                        samples.add(null)
                        times.add(null)
                    }
                }
            }
            previous = row
            rows.add(line)
            samples.add(row.sample)
            times.add(row.time)
        }

        require(hasHeader) { "A fájl üres" }
        return CsvRecording(rows, samples, times, packetCount, lostPackets, invalidRows, isTruncated)
    }

    private fun parseRow(line: String): CsvRow? {
        val columns = line.trim().split(',')
        if (columns.size != COLUMN_COUNT) return null
        return try {
            CsvRow(
                time = LocalDateTime.parse(columns[0], CsvFormatter.timeFormat),
                packet = columns[2].toInt(),
                sample = SensorSample(
                    pressure = columns.subList(3, 6).map { it.toInt() },
                    accelerationG = columns.subList(6, 9).map { it.toFloat() },
                ),
            )
        } catch (e: DateTimeParseException) {
            null
        } catch (e: NumberFormatException) {
            null
        }
    }
}
