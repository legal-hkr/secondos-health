package sh.hnet.watch.health.workout

/**
 * Whether whoever trains is moving, by the steps and by the satellites' speeds: what the automatic pause goes by
 * (design SPEC §4.3; owner's D166), and the question whether the workout still goes on ([StillTraining]). Told of each
 * step and each position with its own time – milliseconds after the watch's start –, in order.
 *
 * On foot a step is movement, and a speed is too; what goes on again is told by [EVEN_STEPS] steps in a row, not by a
 * shuffle at a counter. On a bicycle – on anything that carries – only the speed counts: without positions nothing is
 * known, and nothing is said. Pure.
 */
class Movement(private val onFoot: Boolean) {
    /** The last movement of any kind – or when the workout last began to go on ([goes]). */
    var last = 0L
        private set

    /** The last of the movement that goes on evenly: walking, riding; null for none yet. */
    var steady: Long? = null
        private set

    /** The even movement under way: when each of it was, the first of them where it began. */
    private val row = ArrayDeque<Long>()
    private var began: Long? = null
    private var lastFix: Long? = null

    /** The workout begins at [at], or goes on: standing still is counted from there at the earliest. */
    fun goes(at: Long) {
        last = maxOf(last, at)
    }

    /** It is paused: what moves from now on is new. */
    fun halts() {
        row.clear()
        began = null
    }

    /** [count] steps made at [at]. */
    fun steps(count: Int, at: Long) {
        if (!onFoot) return
        last = maxOf(last, at)
        repeat(count) { next(at, EVEN_STEPS, STEP_GAP_MS) }
    }

    /** A position with its [speed] in metres a second, exact to [accuracy] metres. */
    fun fix(at: Long, speed: Float, accuracy: Float) {
        if (accuracy > EXACT_M) return
        if (onFoot) {
            if (speed >= WALKED_M_PER_S) last = maxOf(last, at)
            return
        }
        // Nothing is known of the time without positions: standing still is counted from the first one after it
        if (lastFix.let { it == null || at - it > FIX_GAP_MS }) last = maxOf(last, at)
        lastFix = at
        if (speed >= RIDDEN_M_PER_S) {
            last = maxOf(last, at)
            next(at, EVEN_FIXES, FIX_GAP_MS)
        } else {
            row.clear()
            began = null
        }
    }

    /** Whether movement can be seen at [now]: steps always can, what carries only by positions. */
    fun sees(now: Long): Boolean = onFoot || lastFix.let { it != null && now - it <= FIX_GAP_MS }

    private fun next(at: Long, enough: Int, gapMs: Long) {
        if (row.isNotEmpty() && at - row.last() > gapMs) {
            row.clear()
            began = null
        }
        row += at
        if (row.size >= enough) {
            if (began == null) began = row.first()
            steady = at
            row.removeFirst()
        }
    }

    /**
     * Since when nothing has moved, once that is [STILL_MS] ago; null while something does. [known]: up to when all
     * steps are known – the counter is asked for them.
     */
    fun stillSince(known: Long): Long? {
        val until = if (onFoot) known else lastFix ?: return null
        return last.takeIf { until - it >= STILL_MS }
    }

    /**
     * From when on it may turn out to have been otherwise, with everything known up to [known]: nothing has moved
     * since, and it may be a pause – or, in a pause ([halted]), the first of a movement that isn't an even one yet.
     */
    fun openSince(known: Long, halted: Boolean): Long? =
        when {
            halted -> row.firstOrNull()?.takeIf { known - row.last() <= if (onFoot) STEP_GAP_MS else FIX_GAP_MS }
            onFoot -> last
            // Without positions nothing will ever be known of now
            else -> last.takeIf { sees(known) }
        }

    /** When the even movement under way began; null for none. */
    val goesSince: Long? get() = began

    companion object {
        /** So long without a movement pauses (owner's D166: on his walks a light at a crossing, not every stop). */
        const val STILL_MS = 15_000L

        /** So many steps in a row, none further than [STEP_GAP_MS] from the one before, are walking. */
        const val EVEN_STEPS = 10
        const val STEP_GAP_MS = 2_000L

        /** So many positions in a row with a speed are riding: one alone may be the receiver's mistake. */
        const val EVEN_FIXES = 3
        const val FIX_GAP_MS = 5_000L

        /** Slower than that the receiver's own noise says as much. */
        const val WALKED_M_PER_S = 0.6f
        const val RIDDEN_M_PER_S = 1.2f
        const val EXACT_M = 20f
    }
}
