package com.example.shoemonitor

import kotlin.math.roundToInt

/**
 * The selectable presentations of the ankle sprain demo.
 *
 * The two are equivalent, as (A1 − A2) / A1 = 1 − A2 / A1. Therefore the risk levels and the warning
 * threshold are common, they are only shown on the scale of the selected model.
 */
enum class SprainModel(val tabTitle: String, val formula: String, val explanation: String) {
    OUTER_EDGE(
        tabTitle = "(A1−A2)/A1",
        formula = "(A1 − A2) / A1",
        explanation = "Minél nagyobb, annál nagyobb a kockázat.",
    ) {
        override fun value(load: LoadResult): Float = load.outerEdgePercent

        override fun format(value: Float): String = "${value.roundToInt()} %"

        override fun formatThreshold(thresholdPercent: Int): String = "≥ $thresholdPercent %"

        override fun barFraction(value: Float): Float = value / 100f
    },
    TOE_RATIO(
        tabTitle = "A2/A1",
        formula = "A2 / A1",
        explanation = "Minél közelebb van 1-hez, annál kisebb a kockázat.",
    ) {
        override fun value(load: LoadResult): Float = load.toeRatio

        override fun format(value: Float): String = "%.2f".format(value)

        override fun formatThreshold(thresholdPercent: Int): String =
            "≤ " + format((100 - thresholdPercent) / 100f)

        override fun barFraction(value: Float): Float = value
    };

    /** The number shown for a load */
    abstract fun value(load: LoadResult): Float

    abstract fun format(value: Float): String

    /** The common threshold, given as outer edge percentage, on the scale of this model */
    abstract fun formatThreshold(thresholdPercent: Int): String

    /** Filling of the bar, may be outside of 0..1 */
    abstract fun barFraction(value: Float): Float
}
