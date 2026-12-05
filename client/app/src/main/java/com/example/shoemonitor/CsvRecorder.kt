package com.example.shoemonitor

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.OutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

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
    private val rows = Channel<String>(Channel.UNLIMITED)

    init {
        // Deliberately not tied to a ViewModel scope: the buffered rows must be written after stopping too
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val output = openOutput() ?: throw IOException("A fájl nem nyitható meg")
                output.bufferedWriter().use { writer ->
                    writer.write(CsvFormatter.HEADER)
                    for (chunk in rows) {
                        writer.write(chunk)
                        writer.flush()
                    }
                }
            } catch (e: IOException) {
                onError(e)
            } catch (e: SecurityException) {
                onError(e)
            }
        }
    }

    fun add(packet: SensorPacket, receivedAt: LocalDateTime) {
        rows.trySend(CsvFormatter.format(packet, receivedAt))
    }

    fun stop() {
        rows.close()
    }
}
