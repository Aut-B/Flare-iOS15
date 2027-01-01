package dev.dimension.flare.di

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertTrue

class CommonDefinitionsTest {
    @Test
    fun sharedCoroutineScopeSurvivesUncaughtChildFailure() =
        runBlocking {
            val sharedScope = coroutineScope()
            try {
                val handled = CompletableDeferred<Throwable>()
                val handler = CoroutineExceptionHandler { _, throwable -> handled.complete(throwable) }
                val failingJob =
                    sharedScope.launch(handler) {
                        error("simulated background failure")
                    }
                failingJob.join()
                withTimeout(5_000) { handled.await() }
                assertTrue(sharedScope.isActive)

                val followUp = CompletableDeferred<Unit>()
                sharedScope.launch { followUp.complete(Unit) }
                withTimeout(5_000) { followUp.await() }
            } finally {
                sharedScope.cancel()
            }
        }
}
