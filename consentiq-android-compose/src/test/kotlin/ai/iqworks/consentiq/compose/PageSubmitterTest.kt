package ai.iqworks.consentiq.compose

import ai.iqworks.consentiq.PageConsent
import ai.iqworks.consentiq.PageConsentException
import ai.iqworks.consentiq.RecordedPageConsent
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PageSubmitterTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = ViewModelStore()
    private val recorded = RecordedPageConsent("pc-1", "hash-1", mapOf("item" to true), isRefusal = false)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    // What a recreated activity does: asks its store for the same key and gets the same submitter back.
    private fun submitter(person: PagePerson = PERSON): PageSubmitter =
        ViewModelProvider.create(
            store,
            viewModelFactory { initializer { PageSubmitter(PageConsent("token")) } },
        )[pageSubmitterKey(person), PageSubmitter::class]

    @Test
    fun aSubmitInFlightIsKeptForTheRecreatedForm() =
        runTest(dispatcher) {
            val answer = CompletableDeferred<RecordedPageConsent>()
            val first = submitter()
            first.record { answer.await() }
            advanceUntilIdle()
            assertTrue(first.submitting)

            val restored = submitter()
            assertTrue(restored === first)
            assertTrue(restored.submitting)
            answer.complete(recorded)
            advanceUntilIdle()

            assertFalse(restored.submitting)
            assertEquals(recorded, restored.recorded)
            assertEquals(PageSubmitOutcome.Recorded(recorded), restored.undelivered)
        }

    @Test
    fun aSecondTapWhileSubmittingOrAfterRecordingSendsNothing() =
        runTest(dispatcher) {
            var calls = 0
            val answer = CompletableDeferred<RecordedPageConsent>()
            val submitter = submitter()
            submitter.record {
                calls++
                answer.await()
            }
            submitter.record {
                calls++
                recorded
            }
            answer.complete(recorded)
            advanceUntilIdle()
            submitter.record {
                calls++
                recorded
            }
            advanceUntilIdle()

            assertEquals(1, calls)
        }

    @Test
    fun aFailureIsDeliveredOnceAndAllowsARetry() =
        runTest(dispatcher) {
            val error = PageConsentException(PageConsentException.NETWORK, "offline")
            val submitter = submitter()
            submitter.record { throw error }
            advanceUntilIdle()

            val outcome = submitter.undelivered
            assertEquals(PageSubmitOutcome.Failed(error), outcome)
            assertNull(submitter.recorded)
            submitter.delivered(outcome!!)
            assertNull(submitter.undelivered)

            submitter.record { recorded }
            advanceUntilIdle()
            assertEquals(recorded, submitter.recorded)
        }

    @Test
    fun eachPersonHasTheirOwnSubmitter() {
        assertNotEquals(submitter(PERSON), submitter(PERSON.copy(identifier = "b@example.com")))
        assertNotEquals(pageSubmitterKey(PERSON), pageSubmitterKey(PERSON.copy(identityToken = "other")))
    }

    private companion object {
        val PERSON = PagePerson("token", "https://consent.example.test", "a@example.com", null)
    }
}
