package nl.shieldremote.protocol

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** Blokkerend lezen luistert niet naar annuleren; de socket sluiten breekt het wel af. */
internal suspend fun <T> closeOnCancel(close: () -> Unit, block: suspend () -> T): T = coroutineScope {
    val finished = AtomicBoolean()
    val watcher = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            if (!finished.get()) close()
        }
    }
    try {
        block()
    } finally {
        finished.set(true)
        watcher.cancel()
    }
}
