package ai.iqworks.consentiq

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID

/**
 * Page consent: a named person (email or phone) agreeing to a consent page's items under its privacy
 * notice. Loads the page with [load] and records the decision with [submit] or [refuse]. Every failure
 * is a [PageConsentException] whose [PageConsentException.code] is stable.
 *
 * A captcha, when ConsentIQ asks for one, is drawn in the web view [ConsentIQ.init] sets up, so call
 * that first.
 */
public class PageConsent internal constructor(
    private val token: String,
    apiUrl: String,
    private val identityToken: String?,
    private val logger: ConsentIQLogger,
    private val http: HttpExecutor,
    private val ioDispatcher: CoroutineDispatcher,
    private val callbackDispatcher: () -> CoroutineDispatcher,
    private val attestation: () -> AppAttestation?,
    private val deviceType: () -> String?,
    private val captcha: (baseUrl: String, token: String) -> CaptchaTokenProvider,
    private val deviceLanguage: () -> String,
    private val clock: () -> Long,
    private val newNonce: () -> String,
) {
    @JvmOverloads
    public constructor(
        token: String,
        apiUrl: String = DEFAULT_API_URL,
        identityToken: String? = null,
        debug: Boolean = false,
    ) : this(
        token = token,
        apiUrl = apiUrl,
        identityToken = identityToken,
        logger = AndroidLogger(debug),
        http = HttpUrlConnectionExecutor(),
        ioDispatcher = Dispatchers.IO,
        callbackDispatcher = { Dispatchers.Main.immediate },
        attestation = { ConsentIQ.appAttestation(AndroidLogger(debug)) },
        deviceType = { ConsentIQ.deviceType },
        captcha = ConsentIQ::pageCaptchaProviderFor,
        deviceLanguage = { Locale.getDefault().toLanguageTag() },
        clock = System::currentTimeMillis,
        newNonce = { UUID.randomUUID().toString() },
    )

    private val baseUrl: String = apiUrl.trimEnd('/')

    private val scope by lazy { CoroutineScope(SupervisorJob() + callbackDispatcher()) }

    /**
     * Loads the page in [language] (its base code: `hi-IN` asks for `hi`), or without one in the device's
     * language. When the page does not offer that language, or names none and does not follow the
     * device's, it is loaded in the page's default language instead.
     */
    public suspend fun load(language: String? = null): ConsentPage {
        val named = language?.trim()?.takeIf { it.isNotEmpty() }?.let(::baseTag)
        val asked = named ?: baseTag(deviceLanguage())
        var json = get(asked)
        val wanted = pageLanguageFor(json, asked, followsAsked = named != null)
        if (wanted != null && json.stringOrNull("lang") != wanted) json = get(wanted)
        return try {
            parseConsentPage(json, baseUrl, token)
        } catch (e: JSONException) {
            throw PageConsentException(PageConsentException.SERVER, "ConsentIQ sent a consent page this SDK cannot read")
        }
    }

    /**
     * Records [identifier]'s consent to [page]. [consents] maps item ids to the person's choice; an item
     * left out is not granted, and every required item must be granted. [noticeOpenedAtMillis] is when
     * the person opened the privacy notice ([System.currentTimeMillis]), required when the page says the
     * notice must be opened. It counts only within a day of opening ([isNoticeOpenTimeValid]); an older or
     * future time is refused there with `notice_not_opened`, and elsewhere is not sent. [phoneCountry] is the ISO 3166 alpha-2 country of a phone number typed
     * without `+`; show it to the person, since ConsentIQ reads it before the organization's country.
     */
    public suspend fun submit(
        page: ConsentPage,
        identifier: String,
        consents: Map<String, Boolean>,
        noticeOpenedAtMillis: Long? = null,
        phoneCountry: String? = page.defaultCountry,
    ): RecordedPageConsent {
        requireDrawnNatively(page)
        val person = checkedIdentifier(page, identifier)
        val openedMsAgo = noticeOpenedMsAgo(noticeOpenedAtMillis, clock())
        if (page.requireNoticeView && openedMsAgo == null) {
            throw PageConsentException(
                PageConsentException.NOTICE_NOT_OPENED,
                "This consent page requires the privacy notice to have been opened within the last day",
            )
        }
        val chosen = page.items.associate { it.id to (consents[it.id] == true) }
        if (page.items.any { it.isRequired && chosen[it.id] != true }) {
            throw PageConsentException(PageConsentException.REQUIRED_CONSENT_MISSING, "Every required item must be granted")
        }
        return record(page, person, chosen, refusal = false, noticeOpenedMsAgo = openedMsAgo, phoneCountry = phoneCountry)
    }

    /** Records that [identifier] refused [page]: every item off. Only on a page that records refusals. */
    public suspend fun refuse(
        page: ConsentPage,
        identifier: String,
        phoneCountry: String? = page.defaultCountry,
    ): RecordedPageConsent {
        requireDrawnNatively(page)
        if (!page.recordRefusals) {
            throw PageConsentException(PageConsentException.REFUSALS_NOT_RECORDED, "This consent page does not record refusals")
        }
        val person = checkedIdentifier(page, identifier)
        return record(
            page,
            person,
            page.items.associate { it.id to false },
            refusal = true,
            noticeOpenedMsAgo = null,
            phoneCountry = phoneCountry,
        )
    }

    @JvmOverloads
    public fun loadAsync(
        language: String? = null,
        callback: PageConsentCallback<ConsentPage>,
    ): Job = deliver(callback) { load(language) }

    @JvmOverloads
    public fun submitAsync(
        page: ConsentPage,
        identifier: String,
        consents: Map<String, Boolean>,
        noticeOpenedAtMillis: Long? = null,
        phoneCountry: String? = page.defaultCountry,
        callback: PageConsentCallback<RecordedPageConsent>,
    ): Job = deliver(callback) { submit(page, identifier, consents, noticeOpenedAtMillis, phoneCountry) }

    @JvmOverloads
    public fun refuseAsync(
        page: ConsentPage,
        identifier: String,
        phoneCountry: String? = page.defaultCountry,
        callback: PageConsentCallback<RecordedPageConsent>,
    ): Job = deliver(callback) { refuse(page, identifier, phoneCountry) }

    private fun <T> deliver(
        callback: PageConsentCallback<T>,
        block: suspend () -> T,
    ): Job =
        scope.launch {
            val result =
                try {
                    block()
                } catch (e: PageConsentException) {
                    callback.onError(e)
                    return@launch
                }
            callback.onSuccess(result)
        }

    private fun requireDrawnNatively(page: ConsentPage) {
        if (page.requiresHostedPage) {
            throw PageConsentException(
                PageConsentException.HOSTED_PAGE_REQUIRED,
                "This consent page must be completed on the hosted page (${page.hostedPageReasons.joinToString()}): open hostedPageUrl",
            )
        }
    }

    private fun checkedIdentifier(
        page: ConsentPage,
        identifier: String,
    ): String {
        val trimmed = identifier.trim()
        if (!isValidPageIdentifier(page.identifierType, trimmed)) {
            val kind = if (page.identifierType == PageIdentifierType.PHONE) "phone number" else "email address"
            throw PageConsentException(PageConsentException.INVALID_IDENTIFIER, "Not a valid $kind")
        }
        return trimmed
    }

    private suspend fun record(
        page: ConsentPage,
        identifier: String,
        consents: Map<String, Boolean>,
        refusal: Boolean,
        noticeOpenedMsAgo: Long?,
        phoneCountry: String?,
    ): RecordedPageConsent {
        val nonce = newNonce()
        val device = deviceType()
        val proof = attestation()

        fun body(captchaToken: String?) =
            collectBody(page, identifier, phoneCountry, consents, refusal, nonce, noticeOpenedMsAgo, captchaToken, identityToken, device)

        // ConsentIQ asks no captcha of a verified identity token, so only an anonymous submit solves first.
        val solveFirst = page.requireCaptcha && identityToken == null
        val firstBody = body(if (solveFirst) solveCaptcha(page) else null)
        val firstHeaders = proof?.headers(firstBody).orEmpty()
        logger.debug("[ConsentIQ] Recording page consent")
        var response = post(firstBody, firstHeaders)
        if (!solveFirst && asksForCaptcha(response)) {
            val retryBody = body(solveCaptcha(page))
            // A Play Integrity token is bound to the body and spent once, so the retry is signed afresh.
            val retryHeaders = if (firstHeaders.isEmpty()) emptyMap() else proof?.headers(retryBody).orEmpty()
            response = post(retryBody, retryHeaders)
        }
        if (response.status !in 200..299) throw pageConsentError(response.status, response.body)
        val json =
            runCatching { JSONObject(response.body) }.getOrNull()
                ?: throw PageConsentException(PageConsentException.SERVER, "ConsentIQ sent an unreadable answer")
        val consentId = json.stringOrNull("consentId")?.takeIf { it.isNotBlank() }
        if (!json.optBoolean("success", false) || consentId == null) {
            throw PageConsentException(PageConsentException.SERVER, "ConsentIQ did not confirm the consent")
        }
        return RecordedPageConsent(consentId, json.optString("proofHash"), consents, refusal)
    }

    public companion object {
        /**
         * Whether a privacy notice opened at [openedAtMillis] still counts for [submit]: opened at most a
         * day before [nowMillis], and not more than a minute after it (a clock that runs ahead).
         */
        @JvmStatic
        @JvmOverloads
        public fun isNoticeOpenTimeValid(
            openedAtMillis: Long?,
            nowMillis: Long = System.currentTimeMillis(),
        ): Boolean = noticeOpenedMsAgo(openedAtMillis, nowMillis) != null
    }

    private suspend fun solveCaptcha(page: ConsentPage): String {
        val provider = captcha(baseUrl, page.token)
        if (provider === CaptchaTokenProvider.UNAVAILABLE) {
            throw PageConsentException(
                PageConsentException.CAPTCHA_FAILED,
                "ConsentIQ asked for a captcha, which needs ConsentIQ.init(context, config) to have been called",
            )
        }
        return provider.tokenOrWarn(logger)
            ?: throw PageConsentException(PageConsentException.CAPTCHA_FAILED, "The captcha was not completed")
    }

    private suspend fun get(language: String): JSONObject {
        val url = "$baseUrl/api/public/consent-point/${encodePathSegment(token)}?lang=${URLEncoder.encode(language, "UTF-8")}"
        val response = execute(HttpRequest(method = "GET", url = url))
        if (response.status !in 200..299) throw pageConsentError(response.status, response.body)
        return runCatching { JSONObject(response.body) }.getOrNull()
            ?: throw PageConsentException(PageConsentException.SERVER, "ConsentIQ sent an unreadable consent page")
    }

    private suspend fun post(
        body: String,
        headers: Map<String, String>,
    ): HttpResponse = execute(HttpRequest(method = "POST", url = "$baseUrl/api/public/collect", body = body, headers = headers))

    private suspend fun execute(request: HttpRequest): HttpResponse =
        try {
            withContext(ioDispatcher) { http.execute(request) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.debug("[ConsentIQ] Page consent request failed: ${e.javaClass.simpleName}")
            throw PageConsentException(PageConsentException.NETWORK, "ConsentIQ could not be reached")
        }
}
