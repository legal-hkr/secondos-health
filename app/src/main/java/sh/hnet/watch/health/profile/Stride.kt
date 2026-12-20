package sh.hnet.watch.health.profile

/**
 * The length of a step, in millimetres (LOGIKA §5). Until the watch has measured it with GPS it is taken from the
 * height: 0.415 of it, 0.413 for a woman – the rule of thumb pedometers use; no study stands behind the two numbers
 * (checked 20 Dec 2026), and the owner's own step measured a tenth longer. A start, not a measurement.
 */
object Stride {
    /** The height taken for someone who hasn't said theirs. */
    const val DEFAULT_HEIGHT_CM = 170

    /** What a step length may be, typed or measured (SPEC §3.5: 40–120 cm). Anything else is none. */
    val RANGE_MM = 400..1200

    /** From [heightCm] (0: not said) and whether the profile says female. */
    fun fromHeight(heightCm: Int, female: Boolean): Int {
        val height = if (heightCm > 0) heightCm else DEFAULT_HEIGHT_CM
        return (height * 10 * (if (female) 413 else 415) + 500) / 1000
    }

    /**
     * The step length in use: the one the user typed ([manualMm]), else the one measured ([measuredMm]), else from
     * the height; 0 for one that isn't there.
     */
    fun inUse(manualMm: Int, measuredMm: Int, heightCm: Int, female: Boolean): Int = when {
        manualMm in RANGE_MM -> manualMm
        measuredMm in RANGE_MM -> measuredMm
        else -> fromHeight(heightCm, female)
    }
}
