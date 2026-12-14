package ai.iqworks.consentiq

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URLEncoder

public class ConsentIQApiClient(
    private val propertyKey: String,
    baseUrl: String = DEFAULT_API_URL,
    private val http: HttpExecutor = HttpUrlConnectionExecutor(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val logger: ConsentIQLogger = ConsentIQLogger.NONE,
) {
    public val baseUrl: String = baseUrl.trimEnd('/')

    // Signs each submission so ConsentIQ knows it came from this app; null sends nothing.
    internal var attestation: AppAttestation? = null

    // Sent as context.deviceType on a submission that names none of its own.
    internal var deviceType: String? = null

    @Volatile
    internal var proofRefusedForCaptcha: Boolean = false

    public suspend fun getConfig(): PropertyConfig {
        logger.debug("[ConsentIQ] Fetching config for property $propertyKey")
        return parsePropertyConfig(request("GET", "$baseUrl/api/public/config/$propertyKey"))
    }

    /**
     * The stored consent for [subjectId]. An id the app chose is read with its [identityToken], from the
     * records ConsentIQ verified; an id this SDK generated is read without one.
     */
    public suspend fun getConsent(
        subjectId: String,
        identityToken: String? = null,
    ): ConsentLookup {
        logger.debug("[ConsentIQ] Fetching consent")
        val url = "$baseUrl/api/public/consent/$propertyKey/${encodePathSegment(subjectId)}"
        if (identityToken == null) return parseConsentLookup(request("GET", url))
        return parseConsentLookup(request("POST", url, JSONObject().put("identityToken", identityToken).toString()))
    }

    public suspend fun submitConsent(submission: ConsentSubmission): SubmitResult = send(prepare(submission))

    // Signs the exact body, so a retry with a captcha token is prepared afresh.
    internal suspend fun prepare(
        submission: ConsentSubmission,
        attest: Boolean = true,
    ): PreparedSubmission {
        val withContext =
            if (submission.context?.deviceType == null && deviceType != null) {
                submission.copy(context = (submission.context ?: ConsentContext()).copy(deviceType = deviceType))
            } else {
                submission
            }
        val body = withContext.toJson(propertyKey).toString()
        return PreparedSubmission(withContext.consentMethod, body, if (attest) attestation?.headers(body).orEmpty() else emptyMap())
    }

    internal suspend fun send(prepared: PreparedSubmission): SubmitResult {
        logger.debug("[ConsentIQ] Submitting consent via ${prepared.consentMethod}")
        return parseSubmitResult(request("POST", "$baseUrl/api/public/consent", prepared.body, prepared.headers))
    }

    public suspend fun verifyConsent(consentId: String): VerifyResult =
        parseVerifyResult(request("GET", "$baseUrl/api/public/verify/$consentId"))

    private suspend fun request(
        method: String,
        url: String,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): JSONObject {
        val response =
            withContext(ioDispatcher) {
                http.execute(HttpRequest(method = method, url = url, body = body, headers = headers))
            }
        if (response.status !in 200..299) {
            val error = runCatching { JSONObject(response.body) }.getOrNull()
            val message = error?.stringOrNull("error")
            throw ConsentIQException(message ?: "HTTP ${response.status}", response.status, error?.stringOrNull("errorCode"))
        }
        return try {
            JSONObject(response.body)
        } catch (e: org.json.JSONException) {
            throw ConsentIQException("Invalid JSON response", response.status)
        }
    }
}

internal class PreparedSubmission(
    val consentMethod: String,
    val body: String,
    val headers: Map<String, String>,
) {
    val isAttested: Boolean
        get() = headers.isNotEmpty()
}

internal fun encodePathSegment(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
