package ai.iqworks.consentiq.compose

import ai.iqworks.consentiq.PageConsent
import ai.iqworks.consentiq.PageConsentException
import ai.iqworks.consentiq.RecordedPageConsent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import java.util.UUID

internal sealed interface PageSubmitOutcome {
    data class Recorded(
        val result: RecordedPageConsent,
    ) : PageSubmitOutcome

    data class Failed(
        val error: PageConsentException,
    ) : PageSubmitOutcome
}

// A submit outlives the activity that started it: a rotation mid-request cannot cancel the coroutine
// while the request still lands, which would leave the form live for a second consent.
internal class PageSubmitter(
    val consent: PageConsent,
) : ViewModel() {
    var submitting by mutableStateOf(false)
        private set

    var recorded by mutableStateOf<RecordedPageConsent?>(null)
        private set

    var undelivered by mutableStateOf<PageSubmitOutcome?>(null)
        private set

    fun record(block: suspend () -> RecordedPageConsent) {
        if (submitting || recorded != null) return
        submitting = true
        viewModelScope.launch {
            val outcome =
                try {
                    PageSubmitOutcome.Recorded(block())
                } catch (e: PageConsentException) {
                    PageSubmitOutcome.Failed(e)
                }
            if (outcome is PageSubmitOutcome.Recorded) recorded = outcome.result
            undelivered = outcome
            submitting = false
        }
    }

    fun delivered(outcome: PageSubmitOutcome) {
        if (undelivered === outcome) undelivered = null
    }
}

internal fun pageSubmitterKey(
    person: PagePerson,
    formId: String,
): String = "ai.iqworks.consentiq.PageConsentForm:$person:$formId"

// The store outlives the form, so the key carries an id the form saves: a rotation or a restored
// activity finds its submitter again, while a form closed and opened again starts fresh, and a submit
// still in flight when its form closed never reaches the next one.
@Composable
internal fun rememberPageSubmitter(
    person: PagePerson,
    consent: () -> PageConsent,
): PageSubmitter {
    val formId = rememberSaveable { UUID.randomUUID().toString() }
    val owner = LocalViewModelStoreOwner.current ?: return remember { PageSubmitter(consent()) }
    return viewModel(viewModelStoreOwner = owner, key = pageSubmitterKey(person, formId)) { PageSubmitter(consent()) }
}
