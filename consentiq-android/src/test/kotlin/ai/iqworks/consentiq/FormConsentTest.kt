package ai.iqworks.consentiq

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FormConsentTest {
    private val dispatcher = StandardTestDispatcher()
    private val http = FakeHttpExecutor()
    private val logger = RecordingLogger()
    private val submitted = mutableListOf<FormConsentResult>()
    private val changes = mutableListOf<Map<String, Boolean>>()

    private val configPath = "/api/public/config/${Fixtures.PROPERTY_KEY}"

    @Before
    fun setUp() {
        http.on("GET", configPath, body = Fixtures.configJson())
    }

    private fun form(
        subjectId: String = "user-1",
        channels: List<String> = FormConsent.DEFAULT_CHANNELS,
        sharedConfig: PropertyConfig? = null,
        captcha: CaptchaTokenProvider = CaptchaTokenProvider.UNAVAILABLE,
        identityToken: String? = null,
        identityFor: String? = null,
        attestation: AppAttestation? = null,
        deviceType: String? = null,
    ) = FormConsent(
        propertyKey = Fixtures.PROPERTY_KEY,
        subjectId = subjectId,
        subjectType = "user",
        channels = channels,
        onConsentSubmitted = { submitted += it },
        onConsentChange = { changes += it },
        api = ConsentIQApiClient(Fixtures.PROPERTY_KEY, "http://stub", http, dispatcher),
        logger = logger,
        sharedConfig = { key, baseUrl -> sharedConfig?.takeIf { key == Fixtures.PROPERTY_KEY && baseUrl == "http://stub" } },
        captcha = { captcha },
        identityToken = identityToken,
        identityFor = identityFor,
        attestation = attestation,
        deviceType = deviceType,
    )

    private fun captchaConfig(proofAccepted: Boolean? = null): PropertyConfig =
        parsePropertyConfig(JSONObject(Fixtures.configJson(requireCaptcha = true, captchaProofAccepted = proofAccepted)))

    private fun configRequests() = http.requests.count { it.method == "GET" && it.url.endsWith(configPath) }

    @Test
    fun aSubjectIdWithAColonIsRefusedAndNothingIsSent() =
        runTest(dispatcher) {
            assertNull(form(subjectId = "site:user-1").submit())
            assertTrue(http.posts().isEmpty())
            assertTrue(logger.errors.any { it.contains("may not contain ':'") })
        }

    @Test
    fun sendsTheSignedIdentifierWhenTheSubjectIsItWrittenDifferently() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/consent", body = Fixtures.SUBMIT_OK)
            form(subjectId = "Alice@Example.com", identityToken = "v2.1.sig", identityFor = "alice@example.com").submit()
            val post = http.posts().single()
            assertEquals("alice@example.com", post.getString("subjectId"))
            assertEquals("v2.1.sig", post.getString("identityToken"))
        }

    @Test
    fun anAttestedFormSubmitTriesWithoutACaptchaFirstAndCarriesTheDeviceType() =
        runTest(dispatcher) {
            var posts = 0
            http.on("POST", "/api/public/consent") {
                posts++
                if (posts == 1) HttpResponse(428, """{"error":"captcha_required"}""") else HttpResponse(200, Fixtures.SUBMIT_OK)
            }
            val captcha = FakeCaptchaProvider { "tok" }

            val result =
                form(
                    sharedConfig = captchaConfig(proofAccepted = true),
                    captcha = captcha,
                    attestation = AppAttestation({ "proof" }, logger),
                    deviceType = DEVICE_TYPE_TABLET,
                ).submit()

            assertEquals("c-123", result?.consentId)
            val sent = http.posts()
            assertEquals(2, sent.size)
            assertFalse(sent[0].has("captchaToken"))
            assertEquals("tok", sent[1].getString("captchaToken"))
            assertTrue(sent.all { it.getJSONObject("context").getString("deviceType") == "tablet" })
            assertEquals(1, captcha.calls)
        }

    @Test
    fun sendsAnotherSubjectUnsigned() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/consent", body = Fixtures.SUBMIT_OK)
            form(subjectId = "bob@example.com", identityToken = "v2.1.sig", identityFor = "alice@example.com").submit()
            val post = http.posts().single()
            assertEquals("bob@example.com", post.getString("subjectId"))
            assertFalse(post.has("identityToken"))
        }

    @Test
    fun defaultsToTheFourChannelsOff() {
        assertEquals(
            mapOf("email" to false, "sms" to false, "whatsapp" to false, "push" to false),
            FormConsent(propertyKey = Fixtures.PROPERTY_KEY, subjectId = "user-1").consents.value,
        )
    }

    @Test
    fun toggleAndSetReportChanges() {
        val form = form()

        form.toggleChannel("email")
        form.setChannel("sms", true)
        form.toggleChannel("sms")

        assertTrue(form.consents.value.getValue("email"))
        assertFalse(form.consents.value.getValue("sms"))
        assertEquals(3, changes.size)
        assertEquals(form.consents.value, changes.last())
    }

    @Test
    fun submitPostsMarketingConsentsAsUserFormConsent() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/consent", body = Fixtures.SUBMIT_OK)
            val form = form(channels = listOf("email", "sms"))
            form.setChannel("email", true)

            val result = form.submit()

            assertNotNull(result)
            assertEquals("c-123", result!!.consentId)
            assertEquals("abc", result.proofHash)
            assertEquals(mapOf("email" to true, "sms" to false), result.consents)
            val body = http.posts().single()
            assertEquals(Fixtures.PROPERTY_KEY, body.getString("propertyKey"))
            assertEquals("user-1", body.getString("subjectId"))
            assertEquals("site", body.getString("subjectSource"))
            assertEquals("user", body.getString("subjectType"))
            assertEquals("form", body.getString("consentMethod"))
            assertFalse(body.has("cookieConsents"))
            assertTrue(body.getJSONObject("marketingConsents").getBoolean("email"))
            assertFalse(body.getJSONObject("marketingConsents").getBoolean("sms"))
            assertEquals(listOf(result), submitted)
            assertFalse(form.isSubmitting.value)
        }

    @Test
    fun submitWithoutSubjectIdIsANoOp() =
        runTest(dispatcher) {
            assertNull(form(subjectId = "").submit())
            assertTrue(http.requests.isEmpty())
        }

    @Test
    fun failedSubmitLogsAndReturnsNull() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/consent", status = 500, body = """{"error":"Failed to save consent"}""")
            val form = form()

            assertNull(form.submit())

            assertEquals(listOf("[ConsentIQ] Failed to submit form consent: Failed to save consent"), logger.errors)
            assertTrue(submitted.isEmpty())
            assertFalse(form.isSubmitting.value)
        }

    @Test
    fun captchaTokenComesFromTheSharedConfigWithoutFetchingAgain() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/consent", body = Fixtures.SUBMIT_OK)
            val captcha = FakeCaptchaProvider { "tok" }
            val form = form(sharedConfig = captchaConfig(), captcha = captcha)

            assertNotNull(form.submit())

            assertEquals("tok", http.posts().single().getString("captchaToken"))
            assertEquals(1, captcha.calls)
            assertEquals(0, configRequests())
        }

    @Test
    fun configIsFetchedOncePerInstanceWhenNotShared() =
        runTest(dispatcher) {
            http.on("GET", configPath, body = Fixtures.configJson(requireCaptcha = true))
            http.on("POST", "/api/public/consent", body = Fixtures.SUBMIT_OK)
            val captcha = FakeCaptchaProvider { "tok" }
            val form = form(captcha = captcha)

            assertNotNull(form.submit())
            assertNotNull(form.submit())

            assertEquals(1, configRequests())
            assertEquals(2, captcha.calls)
            assertTrue(http.posts().all { it.getString("captchaToken") == "tok" })
        }

    @Test
    fun captchaFailureSendsNothingAndReturnsNull() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/consent", body = Fixtures.SUBMIT_OK)
            val form = form(sharedConfig = captchaConfig(), captcha = FakeCaptchaProvider { throw CaptchaException("timeout") })
            form.setChannel("email", true)

            assertNull(form.submit())

            assertTrue(http.posts().isEmpty())
            assertTrue(submitted.isEmpty())
            assertTrue(form.consents.value.getValue("email"))
            assertFalse(form.isSubmitting.value)
            assertEquals(listOf("[ConsentIQ] Captcha check failed; consent not submitted"), logger.warnings)
            assertTrue(logger.errors.isEmpty())
        }

    @Test
    fun theFormAnswersAChallengeOnceAndSendsItsIdentityToken() =
        runTest(dispatcher) {
            var posts = 0
            http.on("POST", "/api/public/consent") {
                posts++
                if (posts == 1) HttpResponse(428, """{"error":"captcha_required"}""") else HttpResponse(200, Fixtures.SUBMIT_OK)
            }
            val form = form(captcha = FakeCaptchaProvider { "tok" }, identityToken = "v2.1.sig")

            assertNotNull(form.submit())

            val sent = http.posts()
            assertEquals(2, sent.size)
            assertEquals("tok", sent[1].getString("captchaToken"))
            assertEquals(listOf("v2.1.sig", "v2.1.sig"), sent.map { it.getString("identityToken") })
        }

    @Test
    fun theFormGivesUpWhenTheChallengeIsCancelled() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/consent", status = 428, body = """{"error":"captcha_required"}""")
            val form = form(captcha = FakeCaptchaProvider { throw CaptchaException("cancelled") })

            assertNull(form.submit())

            assertEquals(1, http.posts().size)
            assertEquals(listOf("[ConsentIQ] Captcha check failed; consent not submitted"), logger.warnings)
            assertTrue(logger.errors.isEmpty())
        }

    @Test
    fun captchaIsSkippedWhenNotRequired() =
        runTest(dispatcher) {
            http.on("POST", "/api/public/consent", body = Fixtures.SUBMIT_OK)
            val captcha = FakeCaptchaProvider()

            assertNotNull(form(captcha = captcha).submit())

            assertEquals(0, captcha.calls)
            assertFalse(http.posts().single().has("captchaToken"))
        }

    @Test
    fun configFetchFailureStillSubmitsWithoutAToken() =
        runTest(dispatcher) {
            http.on("GET", configPath, status = 503, body = "{}")
            http.on("POST", "/api/public/consent", body = Fixtures.SUBMIT_OK)
            val captcha = FakeCaptchaProvider()
            val form = form(captcha = captcha)

            assertNotNull(form.submit())
            assertNotNull(form.submit())

            assertEquals(0, captcha.calls)
            assertEquals(2, configRequests())
            assertTrue(http.posts().none { it.has("captchaToken") })
        }

    @Test
    fun resetTurnsEveryChannelOff() {
        val form = form(channels = listOf("email", "push"))
        form.setChannel("email", true)
        form.setChannel("push", true)

        form.reset()

        assertEquals(mapOf("email" to false, "push" to false), form.consents.value)
    }
}
