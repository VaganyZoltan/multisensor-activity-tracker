package com.example.shoemonitor

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDateTime

class CsvRecorderTest {

    @Test
    fun writesEveryBufferedRowBeforeStopAndWaitReturns() {
        val output = ByteArrayOutputStream()
        val recorder = CsvRecorder(openOutput = { output }, onError = { throw it })
        val samples = List(ShoeProtocol.SAMPLES_PER_PACKET) {
            SensorSample(pressure = listOf(1, 2, 3), accelerationG = listOf(0f, 1f, -0.5f))
        }

        repeat(100) { recorder.add(SensorPacket('R', it, samples), LocalDateTime.of(2026, 12, 5, 14, 0)) }
        recorder.stopAndWait()

        // Header and the rows of all packets
        assertEquals(1001, output.toString("UTF-8").trimEnd().lines().size)
    }
}
