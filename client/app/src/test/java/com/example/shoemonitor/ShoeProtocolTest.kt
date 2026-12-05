package com.example.shoemonitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ShoeProtocolTest {

    private fun packetBytes(number: Int): ByteArray {
        val buffer = ByteBuffer.allocate(ShoeProtocol.PACKET_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put('R'.code.toByte()).put(number.toByte())
        repeat(ShoeProtocol.SAMPLES_PER_PACKET) {
            buffer.putShort(100).putShort(4092).putShort(-3)
            buffer.putShort(0).putShort(2048).putShort(-2048)
        }
        return buffer.array()
    }

    @Test
    fun parsesFirmwarePacket() {
        val packet = ShoeProtocol.parsePacket(packetBytes(200))!!

        assertEquals(122, ShoeProtocol.PACKET_SIZE)
        assertEquals('R', packet.side)
        assertEquals(200, packet.number)
        assertEquals(10, packet.samples.size)
        assertEquals(listOf(100, 4092, 0), packet.samples.last().pressure)
        assertEquals(1f, packet.samples.last().accelerationG[1], 0.001f)
        assertEquals(-1f, packet.samples.last().accelerationG[2], 0.001f)
    }

    @Test
    fun rejectsIncompletePacket() {
        assertNull(ShoeProtocol.parsePacket(ByteArray(20)))
    }

    @Test
    fun countsLostPacketsAcrossCounterOverflow() {
        val first = SensorReading.next(null, ShoeProtocol.parsePacket(packetBytes(254))!!)
        val second = SensorReading.next(first, ShoeProtocol.parsePacket(packetBytes(1))!!)

        assertEquals(2, second.receivedPackets)
        assertEquals(2, second.lostPackets)
        // Two received and two lost packets, the lost samples are marked with null
        assertEquals(40, second.history.size)
        assertEquals(20, second.history.count { it == null })
    }

    @Test
    fun detectsWeakConnectionFromRecentLosses() {
        fun packet(number: Int) = ShoeProtocol.parsePacket(packetBytes(number))!!
        var reading = SensorReading.next(null, packet(0))
        // Four lost packets are still tolerated, the fifth one is too much
        reading = SensorReading.next(reading, packet(5))
        assertEquals(false, reading.isLossy)
        reading = SensorReading.next(reading, packet(7))
        assertEquals(true, reading.isLossy)

        // Recovers after three seconds without losses
        for (number in 8..37) reading = SensorReading.next(reading, packet(number))
        assertEquals(false, reading.isLossy)
    }

    @Test
    fun keepsOnlyTheLatestSamples() {
        var reading: SensorReading? = null
        repeat(200) { reading = SensorReading.next(reading, ShoeProtocol.parsePacket(packetBytes(it))!!) }

        assertEquals(ShoeProtocol.HISTORY_SIZE, reading!!.history.size)
    }
}
