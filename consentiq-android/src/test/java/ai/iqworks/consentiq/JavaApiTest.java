package ai.iqworks.consentiq;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import kotlinx.coroutines.Job;
import org.junit.Test;

public class JavaApiTest {
    @Test
    public void theBuilderKeepsTheDefaultsItIsNotGiven() {
        ConsentIQConfig config = ConsentIQConfig.builder("pk_java").build();

        assertEquals(new ConsentIQConfig("pk_java", ModelsKt.DEFAULT_API_URL, null, true, true, null, false, null, null,
                null, null, null, null, null, null, null), config);
    }

    @Test
    public void theBuilderSetsEveryFieldAndWrapsTheListeners() {
        List<String> calls = new ArrayList<>();
        ConsentIQConfig config = ConsentIQConfig.builder("pk_java")
                .apiUrl("https://consent.example.test")
                .subjectId("user-1")
                .autoGenerateSubjectId(false)
                .autoShow(false)
                .language("hi")
                .debug(true)
                .identityToken("v2.1.sig")
                .playIntegrityCloudProjectNumber(42L)
                .onConsentChange((consent, marketing) -> calls.add("change " + consent.get("analytics")))
                .onOpen(() -> calls.add("open"))
                .onAccept(info -> calls.add("accept " + info.getScope()))
                .onReject(info -> calls.add("reject"))
                .onSave(info -> calls.add("save"))
                .onClose(() -> calls.add("close"))
                .onError(info -> calls.add("error " + info.getCode()))
                .build();

        assertEquals("https://consent.example.test", config.getApiUrl());
        assertEquals("user-1", config.getSubjectId());
        assertFalse(config.getAutoGenerateSubjectId());
        assertFalse(config.getAutoShow());
        assertEquals("hi", config.getLanguage());
        assertTrue(config.getDebug());
        assertEquals("v2.1.sig", config.getIdentityToken());
        assertEquals(Long.valueOf(42L), config.getPlayIntegrityCloudProjectNumber());

        Map<String, Boolean> consent = Collections.singletonMap("analytics", true);
        config.getOnConsentChange().invoke(consent, Collections.emptyMap());
        config.getOnOpen().invoke();
        config.getOnAccept().invoke(new AcceptInfo("all", consent));
        config.getOnReject().invoke(new RejectInfo(consent));
        config.getOnSave().invoke(new SaveInfo(consent));
        config.getOnClose().invoke();
        config.getOnError().invoke(new ErrorInfo("config_load_failed", null));

        assertEquals(
                List.of("change true", "open", "accept all", "reject", "save", "close", "error config_load_failed"),
                calls);
    }

    @Test
    public void aNullListenerLeavesTheCallbackUnset() {
        ConsentIQConfig config = new ConsentIQConfig.Builder("pk_java").onOpen(null).onError(null).build();

        assertNull(config.getOnOpen());
        assertNull(config.getOnError());
    }

    @Test
    public void pageConsentNeedsOnlyItsToken() {
        PageConsent page = new PageConsent("token-1");
        PageConsent withUrl = new PageConsent("token-1", "https://consent.example.test");

        assertNotNull(page);
        assertNotNull(withUrl);
        assertEquals("not_found", PageConsentException.NOT_FOUND);
        assertEquals("child_page", ConsentPage.REASON_CHILD_PAGE);
    }

    // Compiled, not run: Java callers must reach every async call without passing the optional arguments.
    @SuppressWarnings("unused")
    private static void asyncCallsCompileFromJava(PageConsent consent, ConsentPage page) {
        PageConsentCallback<ConsentPage> loaded = new PageConsentCallback<ConsentPage>() {
            @Override
            public void onSuccess(ConsentPage result) {
            }

            @Override
            public void onError(PageConsentException error) {
            }
        };
        PageConsentCallback<RecordedPageConsent> recorded = new PageConsentCallback<RecordedPageConsent>() {
            @Override
            public void onSuccess(RecordedPageConsent result) {
            }

            @Override
            public void onError(PageConsentException error) {
            }
        };
        Job a = consent.loadAsync(loaded);
        Job b = consent.loadAsync("hi", loaded);
        Job c = consent.submitAsync(page, "a@example.com", Collections.singletonMap("item", true), recorded);
        Job d = consent.submitAsync(page, "a@example.com", Collections.emptyMap(), System.currentTimeMillis(), recorded);
        Job e = consent.refuseAsync(page, "a@example.com", recorded);
        Job f = consent.submitAsync(page, "98765 43210", Collections.emptyMap(), null, "IN", recorded);
        Job g = consent.refuseAsync(page, "98765 43210", "IN", recorded);
        boolean hosted = page.getRequiresHostedPage();
    }
}
