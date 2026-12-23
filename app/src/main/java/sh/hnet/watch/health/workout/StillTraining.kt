package sh.hnet.watch.health.workout

/** Why a workout may have been forgotten: a calm heart, no movement, a pause that goes on and on (design SPEC §4.6, revision 6). */
enum class Doubt { CALM, STILL, PAUSED }

/** What is asked: whether the workout goes on, for [why], which has been so since [since]; [askedAt]: when it was first asked. All in milliseconds after the watch's start. */
data class Question(val kind: WorkoutKind, val why: Doubt, val since: Long, val askedAt: Long) {
    /** For how many minutes it has been so at [now], by fives: the rule's own fifteen or thirty when it is asked, more for whoever looks later. */
    fun minutes(now: Long): Int = ((now - since) / 60_000 / STEP * STEP).toInt()

    private companion object {
        const val STEP = 5
    }
}

/**
 * Whether a workout may have been forgotten (design SPEC §4.6, revision 6; owner's D167):
 *
 * - the heart rate up to [ABOVE_RESTING] beats above the resting one for [CALM_MS], in every kind – where there is
 *   walking or riding to be seen, only while there is none: whoever walks calmly is training;
 * - without a resting heart rate or without contact with the skin, and in an automatic pause: nothing has moved for
 *   [LONG_MS], in the kinds that move;
 * - a pause of [LONG_MS], by hand or with the watch off the wrist.
 *
 * Asked, it is a question for as long as it is so; answered with "go on", a calm heart isn't asked about again until
 * it has risen and come down, the others after another [LONG_MS]. Nobody answering for [ANSWER_MS] ends the workout
 * where it began to be so ([Question.since]).
 *
 * Told of everything with its own time, milliseconds after the watch's start, in order. Pure.
 *
 * @param resting the resting heart rate; null: not known.
 */
class StillTraining(private val kind: WorkoutKind, private val resting: Int?) {
    /** Whether there is movement to be seen in this kind: steps, or positions. */
    private val moves = kind.gps || kind.motion == Motion.ON_FOOT

    private var halt: Halt? = null
    private var haltedAt = 0L
    private var movedAt = 0L
    private var steadyAt = 0L
    private var touchedAt = 0L

    private val beats = ArrayDeque<Int>()
    private var beatAt: Long? = null
    private var contact = true
    private var calmAt: Long? = null

    /** The calm that goes on was asked about, and the workout goes on: not again until the heart has risen. */
    private var calmAnswered = false

    /** When no movement, or a pause, was last answered with "go on". */
    private var answeredAt = 0L

    /** What is asked now; null: nothing. */
    var question: Question? = null
        private set

    /** The workout begins at [at], or goes on: a heart that was calm in the pause says nothing of the workout. */
    fun goes(at: Long) {
        halt = null
        movedAt = maxOf(movedAt, at)
        touched(at)
    }

    /** It is paused since [at] for the reason [why]. */
    fun halts(why: Halt, at: Long) {
        halt = why
        haltedAt = at
    }

    /** Something moved last at [last], and evenly – walking, riding – last at [steady] ([Movement]). */
    fun moved(last: Long, steady: Long?) {
        movedAt = maxOf(movedAt, last)
        if (steady != null) steadyAt = maxOf(steadyAt, steady)
    }

    /** Nothing is known of movement at [at] – what carries is only seen by positions, and there are none –: that is no standing still. */
    fun unseen(at: Long) {
        movedAt = maxOf(movedAt, at)
    }

    /** Whoever trains did something with the workout at [at] – a set ended: they are there. */
    fun touched(at: Long) {
        touchedAt = maxOf(touchedAt, at)
    }

    /** A reading of the heart rate; null: the sensor sees no skin, or isn't sure. */
    fun beat(at: Long, bpm: Int?) {
        if (bpm == null) {
            contact = false
            beats.clear()
            return
        }
        contact = true
        beatAt = at
        beats += bpm
        if (beats.size > READINGS) beats.removeFirst()
        if (beats.size < READINGS || resting == null) return
        if (beats.sorted()[READINGS / 2] <= resting + ABOVE_RESTING) {
            if (calmAt == null) calmAt = at
        } else {
            calmAt = null
            calmAnswered = false
        }
    }

    /** Since when the heart has been calm with nothing moving; null when it isn't, or that was answered. */
    private fun calmSince(): Long? = calmAt?.takeIf { !calmAnswered }?.let { maxOf(it, touchedAt, if (moves) steadyAt else it) }

    private fun hears(known: Long) = contact && beatAt.let { it != null && known - it <= SILENT_MS }

    private fun paused() = halt == Halt.BY_HAND || halt == Halt.OFF_WRIST

    /** Since when it has been so, for the reason that counts now, with the time that has to pass; null for none. [known]: up to when everything is known. */
    private fun doubts(known: Long): List<Triple<Doubt, Long, Long>> {
        if (paused()) return listOf(Triple(Doubt.PAUSED, haltedAt, maxOf(haltedAt, answeredAt) + LONG_MS))
        val all = ArrayList<Triple<Doubt, Long, Long>>()
        // While the sensor says nothing of the heart nothing is asked about it – unless it has been already: a
        // question isn't taken back by a strap that came loose
        val calm = calmSince().takeIf { hears(known) || question?.why == Doubt.CALM }
        if (calm != null) all += Triple(Doubt.CALM, calm, calm + CALM_MS)
        if (moves && (resting == null || !hears(known) || halt == Halt.STILL)) {
            val still = if (halt == Halt.STILL) haltedAt else movedAt
            all += Triple(Doubt.STILL, still, maxOf(still, answeredAt) + LONG_MS)
        }
        return all
    }

    /** Looks at it all at [now], with everything known up to [known]; gives back what is asked. */
    fun look(now: Long, known: Long): Question? {
        // A calm nobody has heard go on for a while begins anew
        if (question?.why != Doubt.CALM && beatAt.let { it != null && known - it > SILENT_MS }) calmAt = null
        val due = doubts(known).filter { (_, _, at) -> known >= at }
        val before = question
        // What was asked first stays asked while it is so
        val asked = due.firstOrNull { it.first == before?.why && it.second == before.since } ?: due.firstOrNull()
        question = asked?.let { (why, since, _) -> if (why == before?.why && since == before.since) before else Question(kind, why, since, now) }
        return question
    }

    /** "Go on", or the question sent away. */
    fun answered(now: Long) {
        if (question?.why == Doubt.CALM) calmAnswered = true
        answeredAt = now
        question = null
    }

    /** Whether nobody has answered for too long. */
    fun over(now: Long): Boolean = question.let { it != null && now - it.askedAt >= ANSWER_MS }

    /**
     * From when on the workout may turn out to have been over already: its minutes since then aren't told to the day
     * yet – those of a calm heart also while the sensor is silent for a moment. Null while there is no such doubt.
     */
    fun openSince(known: Long): Long? {
        val doubts = doubts(known).filter { it.first != Doubt.PAUSED }.map { it.second } + listOfNotNull(if (paused()) null else calmSince())
        return doubts.filter { halt == null || it < haltedAt }.minOrNull()
    }

    companion object {
        const val ABOVE_RESTING = 15
        const val CALM_MS = 15 * 60_000L
        const val LONG_MS = 30 * 60_000L
        const val ANSWER_MS = 60 * 60_000L

        /** The heart rate of a moment is the middle of so many readings: one wrong word of the sensor is no rise. */
        const val READINGS = 15
        private const val SILENT_MS = 60_000L
    }
}
