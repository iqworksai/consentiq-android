package ai.iqworks.consentiq

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AttestFirstTest {
    private val dispatcher = StandardTestDispatcher()
    private val http = FakeHttpExecutor()
    private val logger = RecordingLogger()
    private var proofs = 0

    private fun api(proof: Boolean): ConsentIQApiClient =
        ConsentIQApiClient(Fixtures.PROPERTY_KEY, "http://stub", http, dispatcher).apply {
            attestation =
                AppAttestation(
                    {
                        proofs++
                        if (proof) "proof-$proofs" else null
                    },
                    logger,
                )
        }

    private fun answers(vararg responses: HttpResponse) {
        var next = 0
        http.on("POST", "/api/public/consent") { responses[minOf(next++, responses.size - 1)] }
    }

    private val ok = HttpResponse(200, Fixtures.SUBMIT_OK)
    private val captchaFailed =
        HttpResponse(400, """{"status":400,"error":"Captcha verification failed. Please try again.","errorCode":"CAPTCHA_FAILED"}""")
    private val captchaRequired = HttpResponse(428, """{"status":428,"error":"captcha_required","errorCode":"CAPTCHA_REQUIRED"}""")

    private suspend fun ConsentIQApiClient.submit(
        requiresCaptcha: Boolean,
        captcha: CaptchaTokenProvider,
        proofAccepted: Boolean? = requiresCaptcha,
    ): SubmitResult? {
        val config =
            parsePropertyConfig(JSONObject(Fixtures.configJson(requireCaptcha = requiresCaptcha, captchaProofAccepted = proofAccepted)))
        return submitWithCaptcha(ConsentSubmission(subjectId = "s"), config, { captcha }, logger)
    }

    @Test
    fun anAttestedSubmitOnARequireCaptchaPropertyGoesFirstWithoutACaptcha() =
        runTest(dispatcher) {
            answers(ok)
            val captcha = FakeCaptchaProvider()

            assertEquals("c-123", api(proof = true).submit(requiresCaptcha = true, captcha)?.consentId)

            val request = http.requests.single()
            assertEquals("proof-1", request.headers[INTEGRITY_HEADER])
            assertFalse(http.posts().single().has("captchaToken"))
            assertEquals(0, captcha.calls)
        }

    @Test
    fun anAttestedSubmitRefusedForWantOfACaptchaSolvesOneAndRetriesOnceSignedAfresh() =
        runTest(dispatcher) {
            for (refusal in listOf(captchaFailed, captchaRequired)) {
                http.requests.clear()
                answers(refusal, ok)
                val captcha = FakeCaptchaProvider { "tok" }

                assertEquals("c-123", api(proof = true).submit(requiresCaptcha = refusal == captchaFailed, captcha)?.consentId)

                val posts = http.posts()
                assertEquals(2, posts.size)
                assertFalse(posts[0].has("captchaToken"))
                assertEquals("tok", posts[1].getString("captchaToken"))
                assertEquals(1, captcha.calls)
                val headers = http.requests.map { it.headers[INTEGRITY_HEADER] }
                assertTrue(headers.all { it != null })
                assertEquals(2, headers.toSet().size)
            }
        }

    @Test
    fun theRetryAfterARefusalIsNotRepeated() =
        runTest(dispatcher) {
            answers(captchaFailed, captchaFailed)
            val captcha = FakeCaptchaProvider { "tok" }

            try {
                api(proof = true).submit(requiresCaptcha = true, captcha)
                fail("expected the second refusal to surface")
            } catch (e: ConsentIQException) {
                assertEquals(400, e.status)
                assertEquals("CAPTCHA_FAILED", e.errorCode)
            }
            assertEquals(2, http.posts().size)
            assertEquals(1, captcha.calls)
        }

    @Test
    fun anAttestedSubmitRefusedForAnotherReasonSolvesNothing() =
        runTest(dispatcher) {
            answers(HttpResponse(400, """{"error":"Invalid input","errorCode":"INVALID_INPUT"}"""))
            val captcha = FakeCaptchaProvider()

            try {
                api(proof = true).submit(requiresCaptcha = true, captcha)
                fail("expected the refusal to surface")
            } catch (e: ConsentIQException) {
                assertEquals("INVALID_INPUT", e.errorCode)
            }
            assertEquals(1, http.posts().size)
            assertEquals(0, captcha.calls)
        }

    @Test
    fun aFailedCaptchaAfterARefusalSendsNothingMore() =
        runTest(dispatcher) {
            answers(captchaFailed, ok)

            assertNull(api(proof = true).submit(requiresCaptcha = true, FakeCaptchaProvider { throw CaptchaException("cancelled") }))

            assertEquals(1, http.posts().size)
            assertEquals(listOf(CAPTCHA_FAILED_WARNING), logger.warnings)
        }

    @Test
    fun withoutAProofARequireCaptchaPropertySolvesUpFrontAndAsksPlayIntegrityOnce() =
        runTest(dispatcher) {
            answers(captchaRequired, ok)
            val captcha = FakeCaptchaProvider { "tok" }

            assertEquals("c-123", api(proof = false).submit(requiresCaptcha = true, captcha)?.consentId)

            val posts = http.posts()
            assertEquals(2, posts.size)
            assertTrue(posts.all { it.getString("captchaToken") == "tok" })
            assertEquals(2, captcha.calls)
            assertEquals(1, proofs)
            assertTrue(http.requests.none { it.headers.containsKey(INTEGRITY_HEADER) })
        }

    @Test
    fun withoutAProofACaptchaFailedAnswerIsNotRetried() =
        runTest(dispatcher) {
            answers(captchaFailed, ok)
            val captcha = FakeCaptchaProvider { "tok" }

            try {
                api(proof = false).submit(requiresCaptcha = true, captcha)
                fail("expected the refusal to surface")
            } catch (e: ConsentIQException) {
                assertTrue(e.isCaptchaFailed)
            }
            assertEquals(1, http.posts().size)
            assertEquals(1, captcha.calls)
        }

    @Test
    fun withoutAProofOrARequirementOnlyA428AsksForACaptcha() =
        runTest(dispatcher) {
            answers(captchaRequired, ok)
            val captcha = FakeCaptchaProvider { "tok" }

            api(proof = false).submit(requiresCaptcha = false, captcha)

            val posts = http.posts()
            assertFalse(posts[0].has("captchaToken"))
            assertEquals("tok", posts[1].getString("captchaToken"))
            assertEquals(1, captcha.calls)
        }

    @Test
    fun withoutTheServersWordAnAttestedSubmitSolvesUpFrontAsBefore() =
        runTest(dispatcher) {
            for (accepted in listOf(null, false)) {
                http.requests.clear()
                answers(ok)
                val captcha = FakeCaptchaProvider { "tok" }

                assertEquals("c-123", api(proof = true).submit(requiresCaptcha = true, captcha, proofAccepted = accepted)?.consentId)

                assertEquals("tok", http.posts().single().getString("captchaToken"))
                assertTrue(
                    http.requests
                        .single()
                        .headers
                        .containsKey(INTEGRITY_HEADER),
                )
                assertEquals(1, captcha.calls)
            }
        }

    @Test
    fun withoutTheServersWordA428IsStillAnsweredOnceSignedAfresh() =
        runTest(dispatcher) {
            answers(captchaRequired, ok)
            val captcha = FakeCaptchaProvider { "tok" }

            api(proof = true).submit(requiresCaptcha = true, captcha, proofAccepted = null)

            assertEquals(2, http.posts().size)
            assertEquals(2, captcha.calls)
            assertEquals(
                2,
                http.requests
                    .map { it.headers[INTEGRITY_HEADER] }
                    .toSet()
                    .size,
            )
        }

    @Test
    fun captchaProofAcceptedIsReadFromTheConfigAndFalseWhenAbsent() {
        assertTrue(
            parsePropertyConfig(JSONObject(Fixtures.configJson(requireCaptcha = true, captchaProofAccepted = true))).captchaProofAccepted,
        )
        assertFalse(parsePropertyConfig(JSONObject(Fixtures.configJson(requireCaptcha = true))).captchaProofAccepted)
    }

    @Test
    fun errorCodeIsReadWhenPresentAndNullOtherwise() =
        runTest(dispatcher) {
            for ((body, code) in listOf(
                """{"error":"x","errorCode":"RATE_LIMITED"}""" to "RATE_LIMITED",
                """{"error":"x"}""" to null,
                "<html>" to null,
            )) {
                http.on("POST", "/api/public/consent", status = 429, body = body)
                try {
                    api(proof = false).submitConsent(ConsentSubmission(subjectId = "s"))
                    fail("expected a refusal")
                } catch (e: ConsentIQException) {
                    assertEquals(429, e.status)
                    assertEquals(code, e.errorCode)
                }
            }
        }
}
