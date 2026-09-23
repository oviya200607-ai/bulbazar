package org.itantra.app.speech

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/** One inference worker; bounded backlog, independent of microphone capture. */
internal class CallPhraseProcessor<T : Any, R : Any>(
    capacity: Int = 3,
    private val decode: (T) -> R,
    private val result: (R) -> Unit,
    private val failure: (Throwable) -> Unit,
) : AutoCloseable {
    private val pending = ArrayBlockingQueue<T>(capacity)
    private val running = AtomicBoolean(true)
    private val deliveryLock = Any()
    private val worker = Thread({
        while (running.get()) {
            try {
                val item = pending.take()
                if (!running.get()) break
                val decoded = decode(item)
                synchronized(deliveryLock) { if (running.get()) result(decoded) }
            } catch (_: InterruptedException) {
                if (!running.get()) break
            } catch (error: Throwable) {
                synchronized(deliveryLock) { if (running.get()) failure(error) }
                close()
            }
        }
    }, "iTantra-call-inference").apply { isDaemon = true; start() }

    /** False means overload or cancellation. Caller must report overload, never silently drop speech. */
    fun offer(item: T): Boolean = synchronized(deliveryLock) {
        running.get() && pending.offer(item)
    }

    override fun close() {
        synchronized(deliveryLock) { running.set(false); pending.clear() }
        worker.interrupt()
    }
}
