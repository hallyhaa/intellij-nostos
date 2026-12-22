package org.babelserver.intellijnostos.lsp

/**
 * Decides whether a crashed language server is started again, and how long to
 * wait first. Each crash inside the sliding window uses up one entry in
 * [delaysMs]. When none are left the policy gives up, since a crash caused by
 * the content of an open file would otherwise repeat for ever.
 *
 * Not thread-safe. The caller supplies the locking and a monotonic clock.
 */
internal class NostosLspRestartPolicy(
    private val delaysMs: List<Long> = listOf(1_000, 5_000, 15_000),
    private val windowMs: Long = 180_000,
) {
    private val crashes = ArrayDeque<Long>()

    /** Records a crash at [nowMs] and returns the delay before the next start, or null to give up. */
    fun nextDelayMs(nowMs: Long): Long? {
        while (crashes.isNotEmpty() && nowMs - crashes.first() > windowMs) crashes.removeFirst()
        crashes.addLast(nowMs)
        return delaysMs.getOrNull(crashes.size - 1)
    }

    fun reset() = crashes.clear()
}
