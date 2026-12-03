package io.github.tanay7.photostudio.engine

import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Lets a render that is no longer wanted (the user moved the slider again) stop between two chunks of rows. */
class CancelToken {
    @Volatile var cancelled = false
        private set

    fun cancel() { cancelled = true }
    fun check() { if (cancelled) throw CancellationException("render cancelled") }
}

/**
 * Spreads pixel work over every core. Work is cut into more chunks than there are threads and each thread takes the
 * next free chunk, so big and little cores both stay busy until the end; the calling thread works too, so a nested
 * call (a band of an export running a pass that is itself parallel) can always finish on its own and never waits on
 * a busy pool.
 */
object Parallel {
    val threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 8)

    private val pool = Executors.newFixedThreadPool((threads - 1).coerceAtLeast(1)) { r ->
        Thread(r, "photo-pixels").apply { isDaemon = true }
    }

    /** Runs [block] over [0, n) in chunks of about [grain] items on all cores, and returns when every chunk is done. */
    fun forRange(n: Int, grain: Int = 16, token: CancelToken? = null, block: (from: Int, to: Int) -> Unit) {
        if (n <= 0) return
        val chunks = ((n + grain - 1) / grain).coerceIn(1, threads * 4)
        if (chunks == 1 || threads == 1) {
            token?.check()
            block(0, n)
            return
        }
        val size = (n + chunks - 1) / chunks
        val next = AtomicInteger(0)
        val done = CountDownLatch(chunks)
        val error = AtomicReference<Throwable?>(null)
        val work = Runnable {
            while (true) {
                val c = next.getAndIncrement()
                if (c >= chunks) break
                try {
                    if (error.get() == null) {
                        token?.check()
                        val from = c * size
                        val to = minOf(n, from + size)
                        if (from < to) block(from, to)
                    }
                } catch (t: Throwable) {
                    error.compareAndSet(null, t)
                } finally {
                    done.countDown()
                }
            }
        }
        repeat(minOf(threads - 1, chunks - 1)) { pool.execute(work) }
        work.run()
        done.await()
        error.get()?.let { throw it }
    }
}
