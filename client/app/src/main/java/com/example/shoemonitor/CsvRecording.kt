package com.example.shoemonitor

import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeParseException

private const val COLUMN_COUNT = 9

/** About three quarters of an hour with two shoes, larger files are cut off to protect the memory */
private const val MAX_ROWS = 500_000

/** Longest time span shown on the charts: 6 hours */
private const val MAX_SLOTS = 6 * 60 * 60 * 1000 / ShoeProtocol.SAMPLE_PERIOD_MS

/** A longer pause between two packets is an outage, which the packet counter can't measure */
private const val OUTAGE_MS = 2_000L

/** The data of one shoe in a recording. */
data class SideRecording(
    /** The samples on the common time axis of the recording, null marks a gap */
    val samples: List<SensorSample?> = emptyList(),
    val sampleCount: Int = 0,
    val receivedPackets: Int = 0,
    val lostPackets: Int = 0,
)

/** A CSV file written by [CsvRecorder], loaded for viewing. */
data class CsvRecording(
    /** The valid data rows as they are in the file */
    val rows: List<String>,
    /** Arrival time of the first row, the beginning of the time axis */
    val startTime: LocalDateTime?,
    /** Both shoes in the order of [ShoeSide], their samples have the same length */
    val sides: List<SideRecording>,
    val invalidRows: Int,
    val isTruncated: Boolean,
) {
    val length: Int get() = sides.maxOf { it.samples.size }

    fun side(side: ShoeSide): SideRecording = sides[side.ordinal]
}

private class CsvRow(val time: LocalDateTime, val side: ShoeSide, val packet: Int, val sample: SensorSample)

private class SideBuilder {
    val samples = mutableListOf<SensorSample?>()
    var last: CsvRow? = null
    var sampleCount = 0
    var receivedPackets = 0
    var lostPackets = 0

    /** Adds the row to the time axis, returns false if it is beyond the end of the longest axis. */
    fun add(row: CsvRow, startTime: LocalDateTime): Boolean {
        val previous = last
        if (previous == null || previous.packet != row.packet || previous.time != row.time) {
            // First row of a packet: decide where the packet belongs on the time axis
            val arrivalSlot = Duration.between(startTime, row.time).toMillis() / ShoeProtocol.SAMPLE_PERIOD_MS
            val slot = if (previous == null) {
                arrivalSlot
            } else {
                val lost = (row.packet - previous.packet - 1) and 0xFF
                lostPackets += lost
                if (Duration.between(previous.time, row.time).toMillis() > OUTAGE_MS) {
                    arrivalSlot
                } else {
                    // Consecutive packets are placed by their numbers, as the arrival times jitter
                    samples.size + lost * ShoeProtocol.SAMPLES_PER_PACKET.toLong()
                }
            }
            if (slot >= MAX_SLOTS) return false
            while (samples.size < slot) samples.add(null)
            receivedPackets++
        }
        last = row
        samples.add(row.sample)
        sampleCount++
        return true
    }

    fun build(length: Int): SideRecording {
        while (samples.size < length) samples.add(null)
        return SideRecording(samples, sampleCount, receivedPackets, lostPackets)
    }
}

object CsvParser {

    /** @throws IllegalArgumentException if the file is not a recording of this app */
    fun parse(lines: Sequence<String>): CsvRecording {
        val rows = mutableListOf<String>()
        val builders = ShoeSide.entries.map { SideBuilder() }
        var startTime: LocalDateTime? = null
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
            val start = startTime ?: row.time.also { startTime = it }
            if (!builders[row.side.ordinal].add(row, start)) {
                isTruncated = true
                break
            }
            rows.add(line)
        }

        require(hasHeader) { "A fájl üres" }
        val length = builders.maxOf { it.samples.size }
        return CsvRecording(rows, startTime, builders.map { it.build(length) }, invalidRows, isTruncated)
    }

    private fun parseRow(line: String): CsvRow? {
        val columns = line.trim().split(',')
        if (columns.size != COLUMN_COUNT) return null
        val side = ShoeSide.entries.firstOrNull { it.code.toString() == columns[1] } ?: return null
        return try {
            CsvRow(
                time = LocalDateTime.parse(columns[0], CsvFormatter.timeFormat),
                side = side,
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
