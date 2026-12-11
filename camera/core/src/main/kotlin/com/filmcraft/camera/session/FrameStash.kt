package com.filmcraft.camera.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout

/**
 * Holds frames from ONE output stream, keyed by sensor timestamp, until the capture that asked
 * for them collects them. Each stream (YUV, RAW) has its own stash and its own waiters: frames of
 * the same shot share a timestamp, so a shared waiter table would let a RAW frame wake the code
 * waiting for the YUV frame (the "Image for <ts> missing" failure).
 *
 * Frames nobody waits for are released, keeping at most [keep] of them (the camera's ImageReader
 * has a small fixed number of buffers). Thread-safe; [close] releases a frame.
 */
class FrameStash<T : Any>(@Volatile var keep: Int, private val close: (T) -> Unit) {
    private val frames = HashMap<Long, T>()
    private val waiters = HashMap<Long, CompletableDeferred<T>>()

    /** Called from the reader thread for every new frame. */
    fun put(timestamp: Long, frame: T) {
        val waiter: CompletableDeferred<T>?
        val dropped = ArrayList<T>()
        synchronized(this) {
            waiter = waiters.remove(timestamp)
            if (waiter == null) {
                frames.put(timestamp, frame)?.let { dropped += it }
                if (frames.size > keep) {
                    frames.keys.sorted().dropLast(keep).forEach { k -> frames.remove(k)?.let { dropped += it } }
                }
            }
        }
        dropped.forEach(close)
        if (waiter != null && !waiter.complete(frame)) close(frame) // waiter was cancelled meanwhile
    }

    /** Returns the frame with [timestamp], waiting up to [timeoutMs] for it to arrive. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun take(timestamp: Long, timeoutMs: Long): T {
        val d: CompletableDeferred<T>
        synchronized(this) {
            frames.remove(timestamp)?.let { return it }
            d = CompletableDeferred()
            waiters[timestamp] = d
        }
        try {
            return withTimeout(timeoutMs) { d.await() }
        } catch (t: Throwable) {
            synchronized(this) { waiters.remove(timestamp) }
            // The frame may have been handed over just as we gave up: release it.
            if (d.isCompleted && !d.isCancelled) runCatching { close(d.getCompleted()) }
            d.cancel()
            throw t
        }
    }

    /** Releases everything (session closing). Pending [take] calls fail. */
    fun clear() {
        val all: List<T>
        val pending: List<CompletableDeferred<T>>
        synchronized(this) {
            all = frames.values.toList(); frames.clear()
            pending = waiters.values.toList(); waiters.clear()
        }
        all.forEach(close)
        pending.forEach { it.cancel() }
    }

    val size: Int get() = synchronized(this) { frames.size }
}
