package ai.iqworks.consentiq.compose;

import static org.junit.Assert.assertFalse;

import ai.iqworks.consentiq.PageConsentException;
import ai.iqworks.consentiq.RecordedPageConsent;
import org.junit.Test;

public class PageConsentFormViewJavaTest {
    @Test
    public void aJavaListenerNeedsOnlyOnRecorded() {
        PageConsentFormView.Listener listener = new PageConsentFormView.Listener() {
            @Override
            public void onRecorded(RecordedPageConsent result) {
            }
        };

        listener.onError(new PageConsentException(PageConsentException.NETWORK, "offline"));
        assertFalse(listener.onHostedPage("https://consent.example.test/portal/consent/t"));
    }
}
