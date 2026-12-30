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

    // What a recreated activity does: asks its store for the same key (same person, same saved form id)
    // and gets the same submitter back. A form opened again saves a new form id.
    private fun submitter(
        person: PagePerson = PERSON,
        formId: String = FORM,
    ): PageSubmitter =
        ViewModelProvider.create(
            store,
            viewModelFactory { initializer { PageSubmitter(PageConsent("token")) } },
        )[pageSubmitterKey(person, formId), PageSubmitter::class]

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
        assertNotEquals(pageSubmitterKey(PERSON, FORM), pageSubmitterKey(PERSON.copy(identityToken = "other"), FORM))
    }

    @Test
    fun aFormOpenedAgainAsTheSamePersonStartsFresh() =
        runTest(dispatcher) {
            val closed = submitter()
            closed.record { recorded }
            advanceUntilIdle()
            assertEquals(recorded, closed.recorded)

            val reopened = submitter(formId = "form-2")
            assertTrue(reopened !== closed)
            assertNull(reopened.recorded)
            assertNull(reopened.undelivered)
        }

    @Test
    fun withNoIdentifierTheNextPersonGetsAFreshForm() =
        runTest(dispatcher) {
            val anonymous = PERSON.copy(identifier = null)
            val previous = submitter(anonymous)
            previous.record { recorded }
            advanceUntilIdle()

            val next = submitter(anonymous, "form-2")
            assertNull(next.recorded)
            var calls = 0
            next.record {
                calls++
                recorded
            }
            advanceUntilIdle()
            assertEquals(1, calls)
        }

    @Test
    fun aSubmitInFlightWhenItsFormClosedNeverReachesTheNextForm() =
        runTest(dispatcher) {
            val answer = CompletableDeferred<RecordedPageConsent>()
            val closed = submitter()
            closed.record { answer.await() }
            advanceUntilIdle()

            val next = submitter(formId = "form-2")
            assertFalse(next.submitting)
            answer.complete(recorded)
            advanceUntilIdle()

            assertNull(next.recorded)
            assertNull(next.undelivered)
            assertEquals(recorded, closed.recorded)
        }

    private companion object {
        val PERSON = PagePerson("token", "https://consent.example.test", "a@example.com", null)
        const val FORM = "form-1"
    }
}
