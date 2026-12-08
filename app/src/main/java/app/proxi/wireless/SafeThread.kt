package app.proxi.wireless

/**
 * A thread that can never take the whole app down: anything its code throws is swallowed (the caller's own
 * error handling still runs first). Returns an unstarted thread, like the Thread constructor.
 */
fun safeThread(block: () -> Unit): Thread = Thread {
    try {
        block()
    } catch (e: Throwable) {
        // keep the app alive; the engines log their own failures
    }
}
