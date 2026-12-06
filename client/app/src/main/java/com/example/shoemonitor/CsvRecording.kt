package com.example.shoemonitor

import java.io.File
import java.io.RandomAccessFile
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

private const val COLUMN_COUNT = 9

/** Longest time span of a recording: 24 hours, which also limits the size of an outage gap */
private const val MAX_SLOTS = 24 * 60 * 60 * 1000 / ShoeProtocol.SAMPLE_PERIOD_MS

/** A longer pause between two packets is an outage, which the packet counter can't measure */
private const val OUTAGE_MS = 2_000L

/** The file is indexed at this many rows, a window is read starting from the nearest index point */
private const val CHECKPOINT_ROWS = 1_000

/** After the window, reading goes on this long (in samples) in case the other shoe's rows are late */
private const val LOOKAHEAD_SLOTS = 500

private const val READ_BUFFER_SIZE = 64 * 1024

/** Some programs put this at the beginning of a CSV file */
private val BYTE_ORDER_MARK = 0xFEFF.toChar().toString()

/** Length of "yyyy-MM-dd HH:mm:ss.SSS" */
private const val TIME_LENGTH = 23

private const val MILLIS_PER_DAY = 24L * 60 * 60 * 1000

/** The data of one shoe in a recording, counted over the whole file. */
data class SideRecording(
    val sampleCount: Int = 0,
    val receivedPackets: Int = 0,
    val lostPackets: Int = 0,
)

/** The part of a recording on its common time axis, null samples mark gaps. */
class RecordingWindow(
    /** Index of the first sample on the time axis */
    val start: Int,
    /** Requested length, the actual one is shorter at the end of the recording */
    val size: Int,
    /** Both shoes in the order of [ShoeSide], their samples have the same length */
    val sides: List<List<SensorSample?>>,
    /** The rows of the file belonging to the window */
    val rows: List<String>,
)

/** Where the time axis of one shoe is while reading the file, also used as a restart point. */
internal class SideTracker {
    /** Number of slots on the time axis that are filled or skipped */
    var size = 0
    var hasLast = false
    var lastPacket = 0
    var lastTimeMs = 0L
    var sampleCount = 0
    var receivedPackets = 0
    var lostPackets = 0

    fun copy() = SideTracker().also {
        it.size = size
        it.hasLast = hasLast
        it.lastPacket = lastPacket
        it.lastTimeMs = lastTimeMs
    }

    /** Returns the slot of the sample, or -1 if it is beyond the end of the longest time axis. */
    fun place(timeMs: Long, packet: Int, startMs: Long): Int {
        if (!hasLast || lastPacket != packet || lastTimeMs != timeMs) {
            // First row of a packet: decide where the packet belongs on the time axis
            val arrivalSlot = (timeMs - startMs) / ShoeProtocol.SAMPLE_PERIOD_MS
            val slot = if (!hasLast) {
                arrivalSlot
            } else {
                val lost = (packet - lastPacket - 1) and 0xFF
                lostPackets += lost
                if (timeMs - lastTimeMs > OUTAGE_MS) {
                    arrivalSlot
                } else {
                    // Consecutive packets are placed by their numbers, as the arrival times jitter
                    size + lost * ShoeProtocol.SAMPLES_PER_PACKET.toLong()
                }
            }
            if (slot >= MAX_SLOTS) return -1
            if (slot > size) size = slot.toInt()
            receivedPackets++
        }
        hasLast = true
        lastPacket = packet
        lastTimeMs = timeMs
        sampleCount++
        return size++
    }
}

internal class Checkpoint(val offset: Long, val trackers: List<SideTracker>)

/**
 * An indexed CSV file written by [CsvRecorder].
 *
 * Only the index is kept in memory, the samples are read from the file on demand with [readWindow].
 */
class CsvIndex internal constructor(
    private val file: File,
    private val startTimeMs: Long?,
    private val checkpoints: List<Checkpoint>,
    /** Both shoes in the order of [ShoeSide] */
    val sides: List<SideRecording>,
    /** Length of the time axis in samples */
    val length: Int,
    val rowCount: Int,
    val invalidRows: Int,
    val isTruncated: Boolean,
) {
    /** Arrival time of the first row, the beginning of the time axis */
    val startTime: LocalDateTime? = startTimeMs?.let {
        LocalDateTime.ofEpochSecond(
            Math.floorDiv(it, 1000L),
            Math.floorMod(it, 1000L).toInt() * 1_000_000,
            ZoneOffset.UTC,
        )
    }

    fun side(side: ShoeSide): SideRecording = sides[side.ordinal]

    /**
     * Reads the samples from [start] on.
     *
     * @param checkCancelled called regularly, it can stop the reading by throwing
     */
    fun readWindow(start: Int, size: Int, checkCancelled: () -> Unit = {}): RecordingWindow {
        val startMs = startTimeMs
        val end = minOf(start + size, length)
        val windowLength = end - start
        val empty = List(ShoeSide.entries.size) { emptyList<SensorSample?>() }
        if (startMs == null || windowLength <= 0) return RecordingWindow(start, size, empty, emptyList())

        val samples = List(ShoeSide.entries.size) { arrayOfNulls<SensorSample>(windowLength) }
        val rows = mutableListOf<String>()
        // Both shoes must be before the window at the restart point
        val checkpoint = checkpoints.lastOrNull { point -> point.trackers.all { it.size <= start } }
            ?: checkpoints.first()
        val trackers = checkpoint.trackers.map { it.copy() }
        val reader = RowReader()
        var count = 0

        scanLines(file, checkpoint.offset) { buffer, from, to, _ ->
            if (isBlank(buffer, from, to) || !reader.parse(buffer, from, to)) return@scanLines true
            val slot = trackers[reader.side].place(reader.timeMs, reader.packet, startMs)
            if (slot < 0) return@scanLines false
            if (slot in start until end) {
                samples[reader.side][slot - start] = reader.sample(buffer)
                rows.add(String(buffer, from, to - from, Charsets.US_ASCII))
            }
            if (++count % CHECKPOINT_ROWS == 0) checkCancelled()
            val isDone = trackers.all { it.size >= end } || trackers.maxOf { it.size } >= end + LOOKAHEAD_SLOTS
            !isDone
        }
        return RecordingWindow(start, size, samples.map { it.asList() }, rows)
    }
}

object CsvParser {

    /**
     * Reads through the file once and builds its index, which is fast because only the
     * time, the side and the packet number of each row are processed.
     *
     * @param checkCancelled called regularly, it can stop the reading by throwing
     * @throws IllegalArgumentException if the file is not a recording of this app
     */
    fun index(file: File, checkCancelled: () -> Unit = {}): CsvIndex {
        val trackers = List(ShoeSide.entries.size) { SideTracker() }
        val checkpoints = mutableListOf<Checkpoint>()
        val reader = RowReader()
        var startMs: Long? = null
        var hasHeader = false
        var rowCount = 0
        var invalidRows = 0
        var isTruncated = false

        scanLines(file, 0) { buffer, from, to, offset ->
            if (!hasHeader) {
                val header = String(buffer, from, to - from, Charsets.UTF_8).removePrefix(BYTE_ORDER_MARK).trim()
                require(header == CsvFormatter.HEADER.trim()) { "A fájl nem ennek az alkalmazásnak a felvétele" }
                hasHeader = true
                return@scanLines true
            }
            if (isBlank(buffer, from, to)) return@scanLines true
            if (!reader.parse(buffer, from, to)) {
                invalidRows++
                return@scanLines true
            }
            val start = startMs ?: reader.timeMs.also { startMs = it }
            if (rowCount % CHECKPOINT_ROWS == 0) {
                checkCancelled()
                checkpoints.add(Checkpoint(offset, trackers.map { it.copy() }))
            }
            if (trackers[reader.side].place(reader.timeMs, reader.packet, start) < 0) {
                isTruncated = true
                return@scanLines false
            }
            rowCount++
            true
        }

        require(hasHeader) { "A fájl üres" }
        return CsvIndex(
            file = file,
            startTimeMs = startMs,
            checkpoints = checkpoints,
            sides = trackers.map { SideRecording(it.sampleCount, it.receivedPackets, it.lostPackets) },
            length = trackers.maxOf { it.size },
            rowCount = rowCount,
            invalidRows = invalidRows,
            isTruncated = isTruncated,
        )
    }
}

private fun isBlank(buffer: ByteArray, from: Int, to: Int): Boolean {
    for (i in from until to) if (buffer[i] > ' '.code.toByte()) return false
    return true
}

/**
 * Calls [onLine] with the position of each line of the file from [offset] on, until it returns false.
 * The last parameter is the offset of the line in the file.
 */
private fun scanLines(file: File, offset: Long, onLine: (ByteArray, Int, Int, Long) -> Boolean) {
    RandomAccessFile(file, "r").use { input ->
        input.seek(offset)
        var buffer = ByteArray(READ_BUFFER_SIZE)
        var filled = 0
        var lineStart = 0
        var lineOffset = offset
        val newline = '\n'.code.toByte()
        val carriageReturn = '\r'.code.toByte()

        fun lineEnd(end: Int) = if (end > lineStart && buffer[end - 1] == carriageReturn) end - 1 else end

        while (true) {
            if (filled == buffer.size) {
                if (lineStart > 0) {
                    System.arraycopy(buffer, lineStart, buffer, 0, filled - lineStart)
                    filled -= lineStart
                    lineStart = 0
                } else {
                    buffer = buffer.copyOf(buffer.size * 2)
                }
            }
            val read = input.read(buffer, filled, buffer.size - filled)
            if (read < 0) break
            var i = filled
            filled += read
            while (i < filled) {
                if (buffer[i] == newline) {
                    if (!onLine(buffer, lineStart, lineEnd(i), lineOffset)) return
                    lineOffset += i + 1 - lineStart
                    lineStart = i + 1
                }
                i++
            }
        }
        // The last line may have no line break
        if (lineStart < filled) onLine(buffer, lineStart, lineEnd(filled), lineOffset)
    }
}

/** Reads the values of a row directly from the bytes of the file, without creating strings. */
private class RowReader {
    var timeMs = 0L
    /** Index in [ShoeSide.entries] */
    var side = 0
    var packet = 0

    private var valuesStart = 0
    private var valuesEnd = 0
    private var cachedDateKey = -1
    private var cachedEpochDay = 0L
    private val sideCodes = ByteArray(ShoeSide.entries.size) { ShoeSide.entries[it].code.code.toByte() }

    /** Reads the time, the side and the packet number, returns false if the row is not valid. */
    fun parse(buffer: ByteArray, from: Int, to: Int): Boolean {
        // The time, the side, a packet number of at least one digit and the five remaining values
        if (to - from < TIME_LENGTH + 4 + 5) return false
        val year = digits(buffer, from, 4)
        val month = digits(buffer, from + 5, 2)
        val day = digits(buffer, from + 8, 2)
        val hour = digits(buffer, from + 11, 2)
        val minute = digits(buffer, from + 14, 2)
        val second = digits(buffer, from + 17, 2)
        val millis = digits(buffer, from + 20, 3)
        if (year < 0 || month < 0 || day < 0 || hour < 0 || minute < 0 || second < 0 || millis < 0) return false
        if (!hasSeparators(buffer, from)) return false

        val dateKey = (year * 100 + month) * 100 + day
        if (dateKey != cachedDateKey) {
            cachedEpochDay = try {
                LocalDate.of(year, month, day).toEpochDay()
            } catch (e: DateTimeException) {
                return false
            }
            cachedDateKey = dateKey
        }
        timeMs = cachedEpochDay * MILLIS_PER_DAY + ((hour * 60 + minute) * 60 + second) * 1000L + millis

        side = sideCodes.indexOf(buffer[from + TIME_LENGTH + 1])
        if (side < 0 || buffer[from + TIME_LENGTH + 2] != COMMA) return false

        var i = from + TIME_LENGTH + 3
        var number = 0
        while (i < to && buffer[i] != COMMA) {
            val digit = buffer[i] - ZERO
            if (digit !in 0..9 || i - (from + TIME_LENGTH + 3) >= 3) return false
            number = number * 10 + digit
            i++
        }
        if (i == from + TIME_LENGTH + 3 || i >= to) return false
        packet = number
        valuesStart = i + 1
        valuesEnd = to

        var commas = 0
        for (j in valuesStart until to) if (buffer[j] == COMMA) commas++
        return commas == COLUMN_COUNT - 4
    }

    /** Reads the values of the row [parse] has just accepted, null if one of them is not a number. */
    fun sample(buffer: ByteArray): SensorSample? {
        var position = valuesStart
        val pressure = IntArray(3)
        val acceleration = FloatArray(3)
        for (k in 0 until 6) {
            var end = position
            while (end < valuesEnd && buffer[end] != COMMA) end++
            if (k < 3) {
                pressure[k] = parseInt(buffer, position, end) ?: return null
            } else {
                acceleration[k - 3] = String(buffer, position, end - position, Charsets.US_ASCII)
                    .toFloatOrNull() ?: return null
            }
            position = end + 1
        }
        return SensorSample(pressure.asList(), acceleration.asList())
    }

    private fun parseInt(buffer: ByteArray, from: Int, to: Int): Int? {
        if (from >= to) return null
        var i = from
        val isNegative = buffer[i] == MINUS
        if (isNegative) i++
        if (i >= to || to - i > 9) return null
        var value = 0
        while (i < to) {
            val digit = buffer[i] - ZERO
            if (digit !in 0..9) return null
            value = value * 10 + digit
            i++
        }
        return if (isNegative) -value else value
    }

    /** The separators are at fixed places: after the year, month, day, hour, minute, second and millis. */
    private fun hasSeparators(buffer: ByteArray, from: Int): Boolean =
        buffer[from + 4] == MINUS && buffer[from + 7] == MINUS && buffer[from + 10] == SPACE &&
            buffer[from + 13] == COLON && buffer[from + 16] == COLON && buffer[from + 19] == DOT &&
            buffer[from + 23] == COMMA

    /** Returns -1 if some of the bytes is not a digit. */
    private fun digits(buffer: ByteArray, from: Int, count: Int): Int {
        var value = 0
        for (i in from until from + count) {
            val digit = buffer[i] - ZERO
            if (digit !in 0..9) return -1
            value = value * 10 + digit
        }
        return value
    }

    private companion object {
        val ZERO = '0'.code.toByte()
        val COMMA = ','.code.toByte()
        val MINUS = '-'.code.toByte()
        val SPACE = ' '.code.toByte()
        val COLON = ':'.code.toByte()
        val DOT = '.'.code.toByte()
    }
}
