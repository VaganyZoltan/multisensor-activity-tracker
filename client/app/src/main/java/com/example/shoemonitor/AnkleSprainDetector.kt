package com.example.shoemonitor

/** Index of the sensor at the outer edge of the sole (S1) in the pressure values */
private const val OUTER_EDGE_SENSOR = 0

/** Index of the sensor under the big toe (S2) */
private const val BIG_TOE_SENSOR = 1

/** Below this S1 value the sensor is considered unloaded, as it is never exactly zero */
private const val UNLOADED_LIMIT = 100

/** Loads with a smaller S1 peak are ignored as noise */
private const val MIN_PEAK = 400

/** Samples this close to the peak count as further maxima, the sums last until the last one */
private const val PEAK_TOLERANCE = 0.95f

/** The decreasing phase has surely started when S1 falls below this part of the peak */
private const val FALLING_LIMIT = 0.5f

/**
 * The evaluation of one rising phase of the load.
 *
 * @param a1 sum of the S1 samples from the start of the load to the last maximum of S1
 * @param a2 sum of the S2 samples of the same time span
 */
data class LoadResult(val a1: Long, val a2: Long) {
    /** (A1 - A2) / A1 in percent: 100 if only the outer edge is loaded, negative if the toe gets more */
    val outerEdgePercent: Float get() = (a1 - a2) * 100f / a1

    /** A2 / A1: usually below 1, the closer to it, the more the big toe takes part */
    val toeRatio: Float get() = a2.toFloat() / a1
}

/**
 * Demo of an ankle sprain risk estimation for one shoe. Processes the packets sample by sample, so
 * a rising phase may span several packets.
 */
class AnkleSprainDetector {

    private enum class Phase { WAITING_FOR_UNLOAD, UNLOADED, RISING }

    // A load which has already started can't be evaluated, so the first thing to see is an unload
    private var phase = Phase.WAITING_FOR_UNLOAD
    private var lastPacketNumber: Int? = null

    private var sum1 = 0L
    private var sum2 = 0L
    private var peak = 0
    private var resultAtLastMaximum = LoadResult(0, 0)

    /** Returns the loads whose rising phase has ended within this packet. */
    fun process(packet: SensorPacket): List<LoadResult> {
        val previousNumber = lastPacketNumber
        // The sums would be wrong with missing samples
        if (previousNumber != null && packet.number != (previousNumber + 1) and 0xFF) {
            phase = Phase.WAITING_FOR_UNLOAD
        }
        lastPacketNumber = packet.number
        return packet.samples.mapNotNull { processSample(it) }
    }

    private fun processSample(sample: SensorSample): LoadResult? {
        val s1 = sample.pressure[OUTER_EDGE_SENSOR]
        val s2 = sample.pressure[BIG_TOE_SENSOR]
        val isUnloaded = s1 < UNLOADED_LIMIT

        when (phase) {
            Phase.WAITING_FOR_UNLOAD -> if (isUnloaded) phase = Phase.UNLOADED

            Phase.UNLOADED -> if (!isUnloaded) {
                phase = Phase.RISING
                sum1 = 0
                sum2 = 0
                peak = 0
                addToRise(s1, s2)
            }

            Phase.RISING -> {
                val hasRealPeak = peak >= MIN_PEAK
                if (hasRealPeak && s1 < peak * FALLING_LIMIT) {
                    phase = if (isUnloaded) Phase.UNLOADED else Phase.WAITING_FOR_UNLOAD
                    return resultAtLastMaximum
                }
                if (isUnloaded) phase = Phase.UNLOADED else addToRise(s1, s2)
            }
        }
        return null
    }

    private fun addToRise(s1: Int, s2: Int) {
        sum1 += s1
        sum2 += s2
        peak = maxOf(peak, s1)
        // Remembers the sums at the latest maximum, the samples after it may belong to the decrease
        if (s1 >= peak * PEAK_TOLERANCE) resultAtLastMaximum = LoadResult(sum1, sum2)
    }
}
