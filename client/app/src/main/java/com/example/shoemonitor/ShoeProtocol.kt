package com.example.shoemonitor

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** The two shoes, in the order in which they are listed in the UI. */
enum class ShoeSide(
    /** Side identifier in the packets and in the CSV files */
    val code: Char,
    /** Advertised BLE name */
    val deviceName: String,
    val shortTitle: String,
) {
    RIGHT('R', "Shoe_R", "Jobb"),
    LEFT('L', "Shoe_L", "Bal");

    val title: String get() = "$shortTitle cipő"

    companion object {
        fun fromName(name: String?): ShoeSide? = entries.firstOrNull { it.deviceName == name }
    }
}

/** GATT identifiers and packet format of the shoe firmware. */
object ShoeProtocol {
    val SENSOR_SERVICE: UUID = shortUuid(0x1523)
    val SENSOR_CHARACTERISTIC: UUID = shortUuid(0x1524)
    val BATTERY_SERVICE: UUID = shortUuid(0x180F)
    val BATTERY_LEVEL_CHARACTERISTIC: UUID = shortUuid(0x2A19)
    val CLIENT_CONFIG_DESCRIPTOR: UUID = shortUuid(0x2902)
    val DEVICE_INFORMATION_SERVICE: UUID = shortUuid(0x180A)

    /** Characteristics of the Device Information Service with their display names */
    val DEVICE_INFO_FIELDS: Map<UUID, String> = linkedMapOf(
        shortUuid(0x2A29) to "Gyártó",
        shortUuid(0x2A24) to "Modell",
        shortUuid(0x2A25) to "Sorozatszám",
        shortUuid(0x2A27) to "Hardververzió",
        shortUuid(0x2A26) to "Firmware-verzió",
        shortUuid(0x2A28) to "Szoftververzió",
    )

    const val REQUESTED_MTU = 247

    const val SAMPLES_PER_PACKET = 10
    private const val HEADER_SIZE = 2
    private const val SAMPLE_SIZE = 12
    const val PACKET_SIZE = HEADER_SIZE + SAMPLES_PER_PACKET * SAMPLE_SIZE

    /** The firmware sends 3755 - ADC value (4/4 gain, 0.9 V reference, 3.3 V supply limit) */
    const val PRESSURE_MAX = 3755

    const val SAMPLE_PERIOD_MS = 10

    /** Length of the live chart: 5 seconds */
    const val LIVE_WINDOW_SAMPLES = 5000 / SAMPLE_PERIOD_MS

    /** Length of the stored history: the live chart can be scrolled back by 10 seconds */
    const val HISTORY_SIZE = LIVE_WINDOW_SAMPLES + 10_000 / SAMPLE_PERIOD_MS

    /** The connection is considered weak if this many packets are lost within the window */
    const val WEAK_LOST_PACKETS = 5
    const val WEAK_WINDOW_SAMPLES = 3000 / SAMPLE_PERIOD_MS

    /** The connection is also considered weak if no packet arrives for this long */
    const val WEAK_SILENCE_MS = 1000L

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
                // The firmware sends 3755 - ADC value as uint16, which wraps around
                // if the ADC reads above 3755. Reading it as signed turns that into 0.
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
    /** The latest samples, oldest first, [ShoeProtocol.SAMPLE_PERIOD_MS] apart. Null marks a lost sample. */
    val history: List<SensorSample?>,
) {
    /** True if many packets have been lost recently */
    val isLossy: Boolean
        get() = history.takeLast(ShoeProtocol.WEAK_WINDOW_SAMPLES).count { it == null } >=
            ShoeProtocol.WEAK_LOST_PACKETS * ShoeProtocol.SAMPLES_PER_PACKET

    companion object {
        /** Adds a new packet to the history and statistics, detecting gaps in the 0-255 packet counter. */
        fun next(previous: SensorReading?, packet: SensorPacket): SensorReading {
            if (previous == null) return SensorReading(packet, 1, 0, packet.samples)
            val gap = (packet.number - previous.packet.number - 1) and 0xFF
            val lostSamples = List<SensorSample?>(gap * ShoeProtocol.SAMPLES_PER_PACKET) { null }
            return SensorReading(
                packet = packet,
                receivedPackets = previous.receivedPackets + 1,
                lostPackets = previous.lostPackets + gap,
                history = (previous.history + lostSamples + packet.samples)
                    .takeLast(ShoeProtocol.HISTORY_SIZE),
            )
        }
    }
}
