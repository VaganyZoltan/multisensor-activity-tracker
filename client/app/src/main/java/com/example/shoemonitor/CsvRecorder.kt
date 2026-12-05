package com.example.shoemonitor

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The received rows are collected in memory and written to the storage this often */
private const val FLUSH_INTERVAL_MS = 1_000L

/** Larger than the data of one flush interval */
private const val BUFFER_SIZE = 64 * 1024

/** The longest time [CsvRecorder.stopAndWait] blocks the caller */
private const val STOP_TIMEOUT_MS = 2_000L

/** Converts sensor packets into CSV rows, one row for each sample. */
object CsvFormatter {
    const val HEADER = "received_at,side,packet,pressure1,pressure2,pressure3,acc_x_g,acc_y_g,acc_z_g\n"

    val timeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    /** @param receivedAt arrival time of the packet, written into each of its rows */
    fun format(packet: SensorPacket, receivedAt: LocalDateTime): String {
        val time = timeFormat.format(receivedAt)
        return buildString {
            packet.samples.forEach { sample ->
                append("$time,${packet.side},${packet.number},")
                append(sample.pressure.joinToString(","))
                sample.accelerationG.forEach { append(",%.4f".format(Locale.US, it)) }
                append('\n')
            }
        }
    }
}

/**
 * Writes the received packets into a CSV file on a background thread until [stop] is called.
 *
 * @param onError called on the background thread if the file can't be written
 */
class CsvRecorder(openOutput: () -> OutputStream?, onError: (Exception) -> Unit) {
    /** Rows to write, null requests a flush */
    private val rows = Channel<String?>(Channel.UNLIMITED)

    // Deliberately not tied to the scope of the caller: the buffered rows must be written after stopping too
    private val writerJob = CoroutineScope(Dispatchers.IO).launch {
        val flushTimer = launch {
            while (true) {
                delay(FLUSH_INTERVAL_MS)
                rows.trySend(null)
            }
        }
        try {
            val output = openOutput() ?: throw IOException("A fájl nem nyitható meg")
            output.writer().buffered(BUFFER_SIZE).use { writer ->
                writer.write(CsvFormatter.HEADER)
                for (chunk in rows) {
                    if (chunk == null) writer.flush() else writer.write(chunk)
                }
            }
        } catch (e: IOException) {
            onError(e)
        } catch (e: SecurityException) {
            onError(e)
        } finally {
            flushTimer.cancel()
        }
    }

    fun add(packet: SensorPacket, receivedAt: LocalDateTime) {
        rows.trySend(CsvFormatter.format(packet, receivedAt))
    }

    fun stop() {
        rows.close()
    }

    /** Stops and blocks until the file has been written. */
    fun stopAndWait() {
        stop()
        runBlocking { withTimeoutOrNull(STOP_TIMEOUT_MS) { writerJob.join() } }
    }
}
