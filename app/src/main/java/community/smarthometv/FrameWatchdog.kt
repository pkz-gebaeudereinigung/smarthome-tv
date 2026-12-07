package community.smarthometv

internal enum class FrameHealth { WAITING, LIVE, STALE }

/** Measures frame delivery, not pixel content or the camera's capture timestamp.
 * Metadata is delivered on the playback thread; state is read on the UI thread.
 */
internal class FrameWatchdog(private val startedAt: Long) {
    private var lastPts: Long? = null
    private var lastFrameAt: Long? = null
    private var rendered = false

    @Synchronized fun frame(pts: Long, now: Long) {
        if (pts != lastPts) {
            lastPts = pts
            lastFrameAt = now
        }
    }

    @Synchronized fun firstRendered(now: Long) {
        if (!rendered) {
            rendered = true
            if (lastFrameAt == null) lastFrameAt = now
        }
    }

    @Synchronized fun hasRendered() = rendered

    @Synchronized fun state(now: Long, playing: Boolean): FrameHealth {
        if (!rendered) return if (now - startedAt >= 25_000L) FrameHealth.STALE else FrameHealth.WAITING
        val age = now - (lastFrameAt ?: startedAt)
        if (age >= 8_000L) return FrameHealth.STALE
        return if (playing && age < 3_000L) FrameHealth.LIVE else FrameHealth.WAITING
    }
}

internal fun retryDelayMs(attempt: Int): Long = minOf(30_000L,2_000L shl attempt.coerceIn(0,4))
