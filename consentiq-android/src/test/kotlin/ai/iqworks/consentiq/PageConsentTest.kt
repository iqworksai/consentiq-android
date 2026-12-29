package ai.iqworks.consentiq

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class PageConsentTest {
    private val dispatcher = StandardTestDispatcher()
    private val http = FakeHttpExecutor()
    private val logger = RecordingLogger()
    private val captchaPages = mutableListOf<Pair<String, String>>()

    private val fixture: String =
        requireNotNull(javaClass.classLoader?.getResource("consent-point.json")) { "fixture missing" }.readText()

    @Before
    fun setUp() {
        http.on("GET", "$LOAD_PATH?lang=en", body = fixture)
    }

    private fun client(
        identityToken: String? = null,
        attestation: AppAttestation? = null,
        deviceType: String? = null,
        captcha: CaptchaTokenProvider = FakeCaptchaProvider(),
        deviceLanguage: String = "en",
    ) = PageConsent(
        token = TOKEN,
        apiUrl = "http://stub/",
        identityToken = identityToken,
        logger = logger,
        http = http,
        ioDispatcher = dispatcher,
        callbackDispatcher = { dispatcher },
        attestation = { attestation },
        deviceType = { deviceType },
        captcha = { baseUrl, token ->
            captchaPages += baseUrl to token
            captcha
        },
        deviceLanguage = { deviceLanguage },
        clock = { NOW },
        newNonce = { "nonce-1" },
    )

    private fun fixtureWith(edit: JSONObject.() -> Unit): String = JSONObject(fixture).apply(edit).toString()

    private fun page(edit: JSONObject.() -> Unit = {}): ConsentPage = parseConsentPage(JSONObject(fixtureWith(edit)), "http://stub", TOKEN)

    private fun phonePage(defaultCountry: String? = "IN") =
        page {
            put("identifierType", "phone")
            put("defaultCountry", defaultCountry ?: JSONObject.NULL)
        }

    private fun allItems(granted: Boolean = true) = mapOf(REQUIRED_ITEM to true, OPTIONAL_ITEM to granted)

    private suspend fun expectError(
        code: String,
        block: suspend () -> Unit,
    ): PageConsentException {
        try {
            block()
        } catch (e: PageConsentException) {
            assertEquals(code, e.code)
            return e
        }
        fail("expected $code")
        throw AssertionError()
    }

    @Test
    fun loadReadsTheConsentPage() =
        runTest(dispatcher) {
            val page = client().load("en")

            assertEquals(TOKEN, page.token)
            assertEquals("en", page.language)
            assertEquals(listOf("en", "hi", "ur"), page.languages.map { it.code })
            assertTrue(page.languages.single { it.code == "ur" }.isRtl)
            assertFalse(page.isRtl)
            assertEquals(PageIdentifierType.EMAIL, page.identifierType)
            assertNull(page.defaultCountry)
            assertEquals("Example Co", page.companyName)
            assertEquals("http://stub/logos/example.png", page.logoUrl)
            assertNull(page.brandColor)
            assertTrue(page.intro!!.startsWith("Example Co, acting as Data Fiduciary"))
            assertEquals("Consent & privacy notice", page.subtitle)
            assertTrue(page.statement!!.startsWith("I have read and understood"))
            assertEquals(listOf(REQUIRED_ITEM, OPTIONAL_ITEM), page.items.map { it.id })
            val required = page.items.first()
            assertEquals("Student onboarding", required.label)
            assertEquals("Process my details to set up and manage my account.", required.description)
            assertTrue(required.isRequired)
            assertEquals(8, required.dataItems.size)
            assertFalse(page.items[1].isRequired)
            assertEquals(
                "http://stub/api/public/privacy/22222222-2222-4222-8222-222222222222?notice=33333333-3333-4333-8333-333333333333",
                page.noticeUrl,
            )
            assertFalse(page.requireNoticeView)
            assertFalse(page.recordRefusals)
            assertFalse(page.requireCaptcha)
            assertEquals("Accept", page.labels["accept"])
            assertEquals("Please enter a valid email address.", page.label("errInvalidEmail"))
            assertNull(page.label("optional"))
            assertEquals("http://stub/portal/consent/$TOKEN?lang=en", page.hostedPageUrl)
            assertEquals(emptyList<String>(), page.hostedPageReasons)
            assertFalse(page.requiresHostedPage)
        }

    @Test
    fun presentationSettingsAreRead() {
        val page =
            page {
                getJSONObject("branding").getJSONObject("presentation").put("brandColor", "#123456").put("requireNoticeView", true)
                put("recordRefusals", true)
                put("requireCaptcha", true)
                put("isRtl", true)
            }

        assertEquals("#123456", page.brandColor)
        assertTrue(page.requireNoticeView)
        assertTrue(page.recordRefusals)
        assertTrue(page.requireCaptcha)
        assertTrue(page.isRtl)
        assertEquals(PageIdentifierFieldMode.EDITABLE, page.identifierFieldMode)
    }

    @Test
    fun theIdentifierFieldModeIsRead() {
        fun mode(value: String) = page { getJSONObject("branding").getJSONObject("presentation").put("identifierFieldMode", value) }

        assertEquals(PageIdentifierFieldMode.READONLY, mode("readonly").identifierFieldMode)
        assertEquals(PageIdentifierFieldMode.HIDDEN, mode("hidden").identifierFieldMode)
        assertEquals(PageIdentifierFieldMode.EDITABLE, mode("editable").identifierFieldMode)
        assertEquals(PageIdentifierFieldMode.EDITABLE, mode("something-new").identifierFieldMode)
    }

    @Test
    fun withoutALanguageTheDevicesIsAskedFor() =
        runTest(dispatcher) {
            http.on("GET", "$LOAD_PATH?lang=hi", body = fixtureWith { put("lang", "hi") })

            assertEquals("hi", client(deviceLanguage = "hi-IN").load().language)
        }

    @Test
    fun aPageThatIgnoresTheDeviceLanguageOpensInItsDefault() =
        runTest(dispatcher) {
            http.on(
                "GET",
                "$LOAD_PATH?lang=hi",
                body =
                    fixtureWith {
                        put("lang", "hi")
                        getJSONObject("branding").getJSONObject("presentation").put("useBrowserLanguage", false)
                    },
            )

            assertEquals("en", client(deviceLanguage = "hi").load().language)
            assertEquals(2, http.requests.size)
            // A language the app names wins over the page's choice not to follow the device.
            assertEquals("hi", client().load("hi").language)
        }

    @Test
    fun aDeviceLanguageThePageDoesNotOfferFallsBackToItsDefault() =
        runTest(dispatcher) {
            http.on("GET", "$LOAD_PATH?lang=fr", body = fixtureWith { put("defaultLanguage", "hi") })
            http.on("GET", "$LOAD_PATH?lang=hi", body = fixtureWith { put("lang", "hi") })

            assertEquals("hi", client(deviceLanguage = "fr-FR").load().language)
            assertEquals(listOf("?lang=fr", "?lang=hi"), http.requests.map { "?" + it.url.substringAfter('?') })
        }

    @Test
    fun anEnglishAnswerForAnEnglishDefaultIsNotLoadedAgain() =
        runTest(dispatcher) {
            http.on("GET", "$LOAD_PATH?lang=fr", body = fixture)

            assertEquals("en", client(deviceLanguage = "fr").load().language)
            assertEquals(1, http.requests.size)
        }

    @Test
    fun aNamedLanguageThePageDoesNotOfferFallsBackToItsDefault() =
        runTest(dispatcher) {
            http.on("GET", "$LOAD_PATH?lang=fr", body = fixtureWith { put("defaultLanguage", "hi") })
            http.on("GET", "$LOAD_PATH?lang=hi", body = fixtureWith { put("lang", "hi") })

            assertEquals("hi", client().load("fr-CA").language)
            assertEquals(listOf("?lang=fr", "?lang=hi"), http.requests.map { "?" + it.url.substringAfter('?') })
        }

    @Test
    fun aNamedLanguageIsAskedForByItsBaseCode() =
        runTest(dispatcher) {
            http.on("GET", "$LOAD_PATH?lang=hi", body = fixtureWith { put("lang", "hi") })

            assertEquals("hi", client(deviceLanguage = "en").load(" hi-IN ").language)
            assertEquals(1, http.requests.size)
        }

    @Test
    fun theLanguageToLoadFollowsTheContract() {
        fun answer(
            lang: String,
            defaultLanguage: String? = "hi",
            followsDevice: Boolean? = null,
        ) = JSONObject(fixture).apply {
            put("lang", lang)
            put("defaultLanguage", defaultLanguage ?: JSONObject.NULL)
            followsDevice?.let { getJSONObject("branding").getJSONObject("presentation").put("useBrowserLanguage", it) }
        }

        assertEquals("ta", pageLanguageFor(answer("ta"), "ta", followsAsked = false))
        assertEquals("ta", pageLanguageFor(answer("ta", followsDevice = false), "ta", followsAsked = true))
        assertEquals("hi", pageLanguageFor(answer("ta", followsDevice = false), "ta", followsAsked = false))
        assertEquals("hi", pageLanguageFor(answer("en"), "fr", followsAsked = true))
        assertEquals("hi", pageLanguageFor(answer("en"), "fr", followsAsked = false))
        assertNull(pageLanguageFor(answer("en", defaultLanguage = null), "fr", followsAsked = true))
    }

    @Test
    fun pagesTheSdkDoesNotDrawGoToTheHostedPage() {
        assertEquals(listOf(ConsentPage.REASON_CHILD_PAGE), page { put("consentVariant", "child") }.hostedPageReasons)
        assertEquals(
            listOf(ConsentPage.REASON_GUARDIAN_GATE),
            page { put("childrenStatementByLang", JSONObject().put("en", "For a child")) }.hostedPageReasons,
        )
        assertEquals(
            listOf(ConsentPage.REASON_GUARDIAN_GATE),
            page { put("disabledStatementByLang", JSONObject().put("hi", "x")) }.hostedPageReasons,
        )
        val requiredField =
            JSONObject()
                .put("attribute_id", "a1")
                .put("label", "Name")
                .put("type", "text")
                .put("required", true)
        val withField = page { getJSONObject("branding").put("fields", JSONArray().put(requiredField)) }
        assertEquals(listOf(ConsentPage.REASON_REQUIRED_FIELDS), withField.hostedPageReasons)
        assertTrue(withField.requiresHostedPage)
        // An older server sends fields as null.
        assertFalse(page { getJSONObject("branding").put("fields", JSONObject.NULL) }.requiresHostedPage)
    }

    @Test
    fun aPageForTheHostedPageIsNeverRecordedNatively() =
        runTest(dispatcher) {
            val child = page { put("consentVariant", "child") }
            expectError(PageConsentException.HOSTED_PAGE_REQUIRED) { client().submit(child, "a@example.com", allItems()) }
            expectError(PageConsentException.HOSTED_PAGE_REQUIRED) {
                client().refuse(page { put("childrenStatementByLang", JSONObject().put("en", "x")) }, "a@example.com")
            }
            assertTrue(http.posts().isEmpty())
        }

    @Test
    fun loadFailuresMapToStableCodes() =
        runTest(dispatcher) {
            http.on("GET", "$LOAD_PATH?lang=fr", status = 404, body = """{"errorCode":"NOT_FOUND","error":"gone"}""")
            http.on("GET", "$LOAD_PATH?lang=de", status = 503, body = """{"errorCode":"SERVICE_UNAVAILABLE"}""")
            http.on("GET", "$LOAD_PATH?lang=es", body = "<html>")
            http.on("GET", "$LOAD_PATH?lang=it", status = 429, body = "")
            http.on("GET", "$LOAD_PATH?lang=pt") { throw IOException("offline") }

            expectError(PageConsentException.NOT_FOUND) { client().load("fr") }
            expectError(PageConsentException.SERVER) { client().load("de") }
            expectError(PageConsentException.SERVER) { client().load("es") }
            expectError(PageConsentException.RATE_LIMITED) { client().load("it") }
            expectError(PageConsentException.NETWORK) { client().load("pt") }
        }

    @Test
    fun submitPostsTheCollectBodyOfTheContract() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/collect", body = RECORDED)
            val page = page()

            val recorded =
                client(identityToken = "v2.9.sig", attestation = AppAttestation({ "proof" }, logger), deviceType = DEVICE_TYPE_TABLET)
                    .submit(page, "  alice@example.com ", mapOf(REQUIRED_ITEM to true), noticeOpenedAtMillis = NOW - 4_000)

            val request = http.requests.single { it.method == "POST" }
            assertEquals("http://stub/api/public/collect", request.url)
            assertEquals("proof", request.headers[INTEGRITY_HEADER])
            val body = JSONObject(request.body!!)
            assertEquals(
                setOf("token", "email", "consentItemConsents", "mode", "lang", "nonce", "noticeOpenedMsAgo", "identityToken", "context"),
                body.keys().asSequence().toSet(),
            )
            assertEquals(TOKEN, body.getString("token"))
            assertEquals("alice@example.com", body.getString("email"))
            val consents = body.getJSONObject("consentItemConsents")
            assertTrue(consents.getBoolean(REQUIRED_ITEM))
            assertFalse(consents.getBoolean(OPTIONAL_ITEM))
            assertEquals("api", body.getString("mode"))
            assertEquals("en", body.getString("lang"))
            assertEquals("nonce-1", body.getString("nonce"))
            assertEquals(4_000L, body.getLong("noticeOpenedMsAgo"))
            assertEquals("v2.9.sig", body.getString("identityToken"))
            assertEquals("tablet", body.getJSONObject("context").getString("deviceType"))

            assertEquals(RecordedPageConsent("pc-1", "hash-1", mapOf(REQUIRED_ITEM to true, OPTIONAL_ITEM to false), false), recorded)
        }

    @Test
    fun aMinimalSubmitSendsNoOptionalFields() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/collect", body = RECORDED)

            client().submit(page(), "a@example.com", allItems(), noticeOpenedAtMillis = NOW + 50)

            val body = http.posts().single()
            assertEquals(
                setOf("token", "email", "consentItemConsents", "mode", "lang", "nonce", "noticeOpenedMsAgo"),
                body.keys().asSequence().toSet(),
            )
            assertEquals(0L, body.getLong("noticeOpenedMsAgo"))
            assertTrue(
                http.requests
                    .single { it.method == "POST" }
                    .headers
                    .isEmpty(),
            )
        }

    @Test
    fun aPhoneGoesAsTypedWithTheDefaultCountryOnlyWhenItHasNoPlus() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/collect", body = RECORDED)

            client().submit(phonePage(), "98765 43210", allItems())
            client().submit(phonePage(), "+91 98765 43210", allItems())
            client().submit(phonePage(defaultCountry = null), "98765 43210", allItems())

            val (local, international, noCountry) = http.posts()
            assertEquals("98765 43210", local.getString("phone"))
            assertEquals("IN", local.getString("phoneCountry"))
            assertFalse(local.has("email"))
            assertEquals("+91 98765 43210", international.getString("phone"))
            assertFalse(international.has("phoneCountry"))
            assertFalse(noCountry.has("phoneCountry"))
        }

    @Test
    fun theCountryTheAppGivesIsSentInPlaceOfTheDefault() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/collect", body = RECORDED)
            val page = phonePage(defaultCountry = "IN").copy(recordRefusals = true)

            client().submit(page, "020 7946 0000", allItems(), phoneCountry = "gb")
            client().submit(page, "020 7946 0000", allItems(), phoneCountry = null)
            client().refuse(page, "020 7946 0000", phoneCountry = "AE")
            client().submit(page, "020 7946 0000", allItems(), phoneCountry = "Britain")

            val (chosen, none, refused, malformed) = http.posts()
            assertEquals("GB", chosen.getString("phoneCountry"))
            assertFalse(none.has("phoneCountry"))
            assertEquals("AE", refused.getString("phoneCountry"))
            assertFalse(malformed.has("phoneCountry"))
        }

    @Test
    fun aRequiredItemNotGrantedIsRefusedLocally() =
        runTest(dispatcher) {
            expectError(PageConsentException.REQUIRED_CONSENT_MISSING) {
                client().submit(page(), "a@example.com", mapOf(REQUIRED_ITEM to false, OPTIONAL_ITEM to true))
            }
            expectError(PageConsentException.REQUIRED_CONSENT_MISSING) { client().submit(page(), "a@example.com", emptyMap()) }
            assertTrue(http.posts().isEmpty())
        }

    @Test
    fun anInvalidIdentifierIsRefusedLocally() =
        runTest(dispatcher) {
            expectError(PageConsentException.INVALID_IDENTIFIER) { client().submit(page(), "not-an-email", allItems()) }
            expectError(PageConsentException.INVALID_IDENTIFIER) { client().submit(page(), "", allItems()) }
            expectError(PageConsentException.INVALID_IDENTIFIER) { client().submit(phonePage(), "12ab", allItems()) }
            assertTrue(http.posts().isEmpty())
        }

    @Test
    fun aPageThatRequiresTheNoticeNeedsItOpened() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/collect", body = RECORDED)
            val page = page { getJSONObject("branding").getJSONObject("presentation").put("requireNoticeView", true) }

            expectError(PageConsentException.NOTICE_NOT_OPENED) { client().submit(page, "a@example.com", allItems()) }
            assertTrue(http.posts().isEmpty())

            client().submit(page, "a@example.com", allItems(), noticeOpenedAtMillis = NOW - 10)
            assertEquals(10L, http.posts().single().getLong("noticeOpenedMsAgo"))
        }

    @Test
    fun aNoticeTimeCountsOnlyWithinADayOfOpening() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/collect", body = RECORDED)
            val page = page { getJSONObject("branding").getJSONObject("presentation").put("requireNoticeView", true) }
            val day = 24 * 60 * 60 * 1000L

            for (stale in listOf(0L, NOW / 1000, NOW - day - 1, NOW + 60_001)) {
                expectError(PageConsentException.NOTICE_NOT_OPENED) {
                    client().submit(page, "a@example.com", allItems(), noticeOpenedAtMillis = stale)
                }
            }
            assertTrue(http.posts().isEmpty())

            client().submit(page, "a@example.com", allItems(), noticeOpenedAtMillis = NOW - day)
            client().submit(page, "a@example.com", allItems(), noticeOpenedAtMillis = NOW + 60_000)
            assertEquals(listOf(day, 0L), http.posts().map { it.getLong("noticeOpenedMsAgo") })
        }

    @Test
    fun aStaleNoticeTimeIsNotSentWhereThePageDoesNotRequireIt() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/collect", body = RECORDED)

            client().submit(page(), "a@example.com", allItems(), noticeOpenedAtMillis = NOW - 25 * 60 * 60 * 1000L)

            assertFalse(http.posts().single().has("noticeOpenedMsAgo"))
        }

    @Test
    fun theNoticeWindowIsPublicForAppsThatDrawTheirOwnScreen() {
        assertTrue(PageConsent.isNoticeOpenTimeValid(NOW - 1000, NOW))
        assertFalse(PageConsent.isNoticeOpenTimeValid(null, NOW))
        assertFalse(PageConsent.isNoticeOpenTimeValid(NOW - 25 * 60 * 60 * 1000L, NOW))
        assertFalse(PageConsent.isNoticeOpenTimeValid(NOW + 120_000, NOW))
    }

    @Test
    fun aRefusalIsSentOnlyWhereThePageRecordsThem() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/collect", body = RECORDED)

            expectError(PageConsentException.REFUSALS_NOT_RECORDED) { client().refuse(page(), "a@example.com") }
            assertTrue(http.posts().isEmpty())

            val recorded = client().refuse(page { put("recordRefusals", true) }, "a@example.com")

            val body = http.posts().single()
            assertTrue(body.getBoolean("refusal"))
            val consents = body.getJSONObject("consentItemConsents")
            assertFalse(consents.getBoolean(REQUIRED_ITEM))
            assertFalse(consents.getBoolean(OPTIONAL_ITEM))
            assertFalse(body.has("noticeOpenedMsAgo"))
            assertTrue(recorded.isRefusal)
        }

    @Test
    fun aChallengeIsSolvedOnceAndTheSameBodyRetriedWithItsNonce() =
        runTest(dispatcher) {
            var posts = 0
            http.on("POST", "/api/public/collect") {
                posts++
                if (posts == 1) HttpResponse(428, CAPTCHA_REQUIRED) else HttpResponse(200, RECORDED)
            }
            val captcha = FakeCaptchaProvider { "turnstile" }

            client(captcha = captcha).submit(page(), "a@example.com", allItems())

            val (first, retry) = http.posts()
            assertFalse(first.has("captchaToken"))
            assertEquals("turnstile", retry.getString("captchaToken"))
            retry.remove("captchaToken")
            assertEquals(first.toString(), retry.toString())
            assertEquals(1, captcha.calls)
            assertEquals(listOf("http://stub" to TOKEN), captchaPages)
        }

    @Test
    fun aSecondChallengeIsNotAnswered() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/collect", status = 428, body = CAPTCHA_REQUIRED)
            val captcha = FakeCaptchaProvider()

            expectError(PageConsentException.CAPTCHA_FAILED) { client(captcha = captcha).submit(page(), "a@example.com", allItems()) }

            assertEquals(2, http.posts().size)
            assertEquals(1, captcha.calls)
        }

    @Test
    fun anAttestedRetryIsSignedAfresh() =
        runTest(dispatcher) {
            var posts = 0
            http.on("POST", "/api/public/collect") {
                posts++
                if (posts == 1) HttpResponse(428, CAPTCHA_REQUIRED) else HttpResponse(200, RECORDED)
            }

            client(attestation = AppAttestation({ nonce -> "proof-$nonce" }, logger)).submit(page(), "a@example.com", allItems())

            val (first, retry) = http.requests.filter { it.method == "POST" }
            assertEquals("proof-${integrityNonce(first.body!!)}", first.headers[INTEGRITY_HEADER])
            assertEquals("proof-${integrityNonce(retry.body!!)}", retry.headers[INTEGRITY_HEADER])
            assertNotEquals(first.headers[INTEGRITY_HEADER], retry.headers[INTEGRITY_HEADER])
        }

    @Test
    fun aPageThatRequiresACaptchaSolvesItBeforeTheFirstPost() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/collect", body = RECORDED)
            val captcha = FakeCaptchaProvider { "upfront" }

            client(captcha = captcha, attestation = AppAttestation({ "proof" }, logger))
                .submit(page { put("requireCaptcha", true) }, "a@example.com", allItems())

            val request = http.requests.single { it.method == "POST" }
            assertEquals("upfront", JSONObject(request.body!!).getString("captchaToken"))
            assertEquals("proof", request.headers[INTEGRITY_HEADER])
            assertEquals(1, captcha.calls)
        }

    @Test
    fun anIdentityTokenPostsFirstOnAPageThatRequiresACaptcha() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/collect", body = RECORDED)
            val captcha = FakeCaptchaProvider { "never" }

            client(identityToken = "id-token", captcha = captcha)
                .submit(page { put("requireCaptcha", true) }, "a@example.com", allItems())

            assertFalse(http.posts().single().has("captchaToken"))
            assertEquals(0, captcha.calls)
        }

    @Test
    fun anIdentityTokenStillAnswersAChallenge() =
        runTest(dispatcher) {
            var posts = 0
            http.on("POST", "/api/public/collect") {
                posts++
                if (posts == 1) HttpResponse(428, CAPTCHA_REQUIRED) else HttpResponse(200, RECORDED)
            }
            val captcha = FakeCaptchaProvider { "turnstile" }

            client(identityToken = "id-token", captcha = captcha)
                .submit(page { put("requireCaptcha", true) }, "a@example.com", allItems())

            val (first, retry) = http.posts()
            assertFalse(first.has("captchaToken"))
            assertEquals("turnstile", retry.getString("captchaToken"))
            assertEquals(1, captcha.calls)
        }

    @Test
    fun aCaptchaRequiredAfterThePageLoadedIsSolvedOnceAndRetried() =
        runTest(dispatcher) {
            var posts = 0
            http.on("POST", "/api/public/collect") {
                posts++
                if (posts == 1) HttpResponse(400, CAPTCHA_FAILED) else HttpResponse(200, RECORDED)
            }
            val captcha = FakeCaptchaProvider { "turnstile" }

            client(captcha = captcha).submit(page(), "a@example.com", allItems())

            val (first, retry) = http.posts()
            assertFalse(first.has("captchaToken"))
            assertEquals("turnstile", retry.getString("captchaToken"))
            retry.remove("captchaToken")
            assertEquals(first.toString(), retry.toString())
            assertEquals(1, captcha.calls)
        }

    @Test
    fun aSolvedCaptchaThatFailsIsNotSolvedAgain() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/collect", status = 400, body = CAPTCHA_FAILED)
            val captcha = FakeCaptchaProvider()

            expectError(PageConsentException.CAPTCHA_FAILED) {
                client(captcha = captcha).submit(page { put("requireCaptcha", true) }, "a@example.com", allItems())
            }

            assertEquals(1, http.posts().size)
            assertEquals(1, captcha.calls)
        }

    @Test
    fun aCaptchaThatCannotBeShownOrFailsIsReported() =
        runTest(dispatcher) {
            val requiresCaptcha = page { put("requireCaptcha", true) }

            val unavailable =
                expectError(PageConsentException.CAPTCHA_FAILED) {
                    client(captcha = CaptchaTokenProvider.UNAVAILABLE).submit(requiresCaptcha, "a@example.com", allItems())
                }
            assertTrue(unavailable.message!!.contains("ConsentIQ.init"))

            expectError(PageConsentException.CAPTCHA_FAILED) {
                client(
                    captcha = FakeCaptchaProvider { throw CaptchaException("timeout") },
                ).submit(requiresCaptcha, "a@example.com", allItems())
            }
            assertTrue(http.posts().isEmpty())
            assertTrue(logger.warnings.contains(CAPTCHA_FAILED_WARNING))
        }

    @Test
    fun submitFailuresMapToStableCodes() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/collect", status = 403, body = """{"errorCode":"FORBIDDEN","field":"mode","error":"prose"}""")
            val error = expectError(PageConsentException.DELIVERY_DISABLED) { client().submit(page(), "a@example.com", allItems()) }
            assertFalse(error.message!!.contains("prose"))

            http.on("POST", "/api/public/collect") { throw IOException("offline") }
            expectError(PageConsentException.NETWORK) { client().submit(page(), "a@example.com", allItems()) }

            http.on("POST", "/api/public/collect", body = "not json")
            expectError(PageConsentException.SERVER) { client().submit(page(), "a@example.com", allItems()) }

            http.on("POST", "/api/public/collect", body = """{"success":false}""")
            expectError(PageConsentException.SERVER) { client().submit(page(), "a@example.com", allItems()) }
        }

    @Test
    fun everyErrorAnswerOfTheContractHasItsCode() {
        fun code(
            status: Int,
            errorCode: String? = null,
            field: String? = null,
        ): String {
            val body = JSONObject()
            errorCode?.let { body.put("errorCode", it) }
            field?.let { body.put("field", it) }
            return pageConsentError(status, body.toString()).code
        }

        assertEquals("required_consent_missing", code(400, "MISSING_REQUIRED_FIELD", "consentItemConsents"))
        assertEquals("invalid_identifier", code(400, "MISSING_REQUIRED_FIELD", "email"))
        assertEquals("invalid_identifier", code(400, "INVALID_INPUT", "phone"))
        assertEquals("captcha_failed", code(400, "CAPTCHA_FAILED"))
        assertEquals("captcha_failed", code(428, "CAPTCHA_REQUIRED"))
        assertEquals("delivery_disabled", code(403, "FORBIDDEN", "mode"))
        assertEquals("refusals_not_recorded", code(403, "FORBIDDEN", "refusal"))
        assertEquals("identity_not_verified", code(403, "IDENTITY_NOT_VERIFIED"))
        assertEquals("not_found", code(404, "NOT_FOUND"))
        assertEquals("rate_limited", code(429, "RATE_LIMITED"))
        assertEquals("refused", code(400, "INVALID_INPUT", "consentItemConsents"))
        assertEquals("refused", code(400, "VALIDATION_ERROR"))
        assertEquals("refused", code(403, "ORIGIN_NOT_ALLOWED"))
        assertEquals("refused", code(403, "FORBIDDEN"))
        assertEquals("server", code(500))
        assertEquals("server", code(502))
        assertEquals("refused", pageConsentError(400, "<html>").code)
    }

    @Test
    fun asyncCallsDeliverTheirResultOrError() =
        runTest(dispatcher) {
            val pages = mutableListOf<ConsentPage>()
            val errors = mutableListOf<PageConsentException>()
            val callback =
                object : PageConsentCallback<ConsentPage> {
                    override fun onSuccess(result: ConsentPage) {
                        pages += result
                    }

                    override fun onError(error: PageConsentException) {
                        errors += error
                    }
                }
            http.on("GET", "$LOAD_PATH?lang=fr", status = 404, body = "{}")

            client().loadAsync("en", callback)
            client().loadAsync("fr", callback)
            advanceUntilIdle()

            assertEquals(TOKEN, pages.single().token)
            assertEquals(PageConsentException.NOT_FOUND, errors.single().code)
        }

    @Test
    fun theCaptchaPageNamesTheConsentPage() {
        assertEquals("https://consent.iqworks.ai/api/public/captcha/mobile?token=t-1", pageCaptchaUrl("https://consent.iqworks.ai/", "t-1"))
        assertEquals("http://10.0.2.2:3000/api/public/captcha/mobile?token=a+b%26c", pageCaptchaUrl("http://10.0.2.2:3000", "a b&c"))
    }

    private companion object {
        const val TOKEN = "00000000-0000-4000-8000-000000000001"
        const val LOAD_PATH = "/api/public/consent-point/$TOKEN"
        const val REQUIRED_ITEM = "22222222-2222-4222-8222-222222222222"
        const val OPTIONAL_ITEM = "66666666-6666-4666-8666-666666666666"
        const val NOW = 1_800_000_000_000L
        const val RECORDED = """{"success":true,"consentId":"pc-1","proofHash":"hash-1","consent":{}}"""
        const val CAPTCHA_REQUIRED = """{"error":"captcha_required","errorCode":"CAPTCHA_REQUIRED"}"""
        const val CAPTCHA_FAILED = """{"error":"Captcha verification failed","errorCode":"CAPTCHA_FAILED"}"""
    }
}
