package com.example.shoemonitor

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** GATT identifiers and packet format of the shoe firmware. */
object ShoeProtocol {
    val SENSOR_SERVICE: UUID = shortUuid(0x1523)
    val SENSOR_CHARACTERISTIC: UUID = shortUuid(0x1524)
    val BATTERY_SERVICE: UUID = shortUuid(0x180F)
    val BATTERY_LEVEL_CHARACTERISTIC: UUID = shortUuid(0x2A19)
    val CLIENT_CONFIG_DESCRIPTOR: UUID = shortUuid(0x2902)

    const val REQUESTED_MTU = 247

    const val SAMPLES_PER_PACKET = 10
    private const val HEADER_SIZE = 2
    private const val SAMPLE_SIZE = 12
    const val PACKET_SIZE = HEADER_SIZE + SAMPLES_PER_PACKET * SAMPLE_SIZE

    const val PRESSURE_MAX = 4092

    /** Raw accelerometer value corresponding to 1 g */
    private const val LSB_PER_G = 2048f

    /** Full scale of the accelerometer in both directions */
    const val ACCELERATION_MAX_G = 16f

    /** Returns null if the data is not a complete sensor packet. */
    fun parsePacket(data: ByteArray): SensorPacket? {
        if (data.size != PACKET_SIZE) return null
        val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val side = buffer.get().toInt().toChar()
        val number = buffer.get().toInt() and 0xFF
        val samples = List(SAMPLES_PER_PACKET) {
            SensorSample(
                // The firmware sends 4092 - ADC value as uint16, which wraps around
                // if the ADC reads above 4092. Reading it as signed turns that into 0.
                pressure = List(3) { buffer.short.toInt().coerceAtLeast(0) },
                accelerationG = List(3) { buffer.short / LSB_PER_G },
            )
        }
        return SensorPacket(side, number, samples)
    }

    private fun shortUuid(id: Int): UUID =
        UUID.fromString("%08x-0000-1000-8000-00805f9b34fb".format(id))
}

data class SensorSample(val pressure: List<Int>, val accelerationG: List<Float>)

data class SensorPacket(val side: Char, val number: Int, val samples: List<SensorSample>)

data class SensorReading(
    val packet: SensorPacket,
    val receivedPackets: Int,
    val lostPackets: Int,
) {
    companion object {
        /** Adds a new packet to the statistics, detecting gaps in the 0-255 packet counter. */
        fun next(previous: SensorReading?, packet: SensorPacket): SensorReading {
            if (previous == null) return SensorReading(packet, receivedPackets = 1, lostPackets = 0)
            val gap = (packet.number - previous.packet.number - 1) and 0xFF
            return SensorReading(packet, previous.receivedPackets + 1, previous.lostPackets + gap)
        }
    }
}
