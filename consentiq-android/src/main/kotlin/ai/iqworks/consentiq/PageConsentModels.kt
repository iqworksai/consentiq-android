package ai.iqworks.consentiq

import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

public enum class PageIdentifierType {
    EMAIL,
    PHONE,
}

public enum class PageIdentifierFieldMode {
    EDITABLE,
    READONLY,
    HIDDEN,
}

public data class PageLanguage(
    val code: String,
    val name: String,
    val nativeName: String?,
    val isRtl: Boolean,
)

public data class PageConsentItem(
    val id: String,
    val label: String,
    val description: String?,
    val dataItems: List<String>,
    val isRequired: Boolean,
)

/** A consent page as ConsentIQ serves it, already in [language]. */
public data class ConsentPage(
    val token: String,
    val language: String,
    val languages: List<PageLanguage>,
    val isRtl: Boolean,
    val identifierType: PageIdentifierType,
    val defaultCountry: String?,
    val companyName: String?,
    val logoUrl: String?,
    val brandColor: String?,
    val intro: String?,
    val subtitle: String?,
    val statement: String?,
    val items: List<PageConsentItem>,
    val noticeUrl: String?,
    val requireNoticeView: Boolean,
    val recordRefusals: Boolean,
    val requireCaptcha: Boolean,
    // The content.ui strings the hosted page shows (accept, reject, email, errInvalidEmail, thankYou, ...).
    val labels: Map<String, String>,
    val hostedPageUrl: String,
    // Why this page must be completed on the hosted page; empty when it can be drawn natively.
    val hostedPageReasons: List<String>,
    // How the form shows an identifier the app passed in; without one the field is always editable.
    val identifierFieldMode: PageIdentifierFieldMode = PageIdentifierFieldMode.EDITABLE,
) {
    val requiresHostedPage: Boolean
        get() = hostedPageReasons.isNotEmpty()

    public fun label(key: String): String? = labels[key]?.takeIf { it.isNotBlank() }

    public companion object {
        public const val REASON_CHILD_PAGE: String = "child_page"
        public const val REASON_GUARDIAN_GATE: String = "guardian_gate"
        public const val REASON_REQUIRED_FIELDS: String = "required_fields"
    }
}

public data class RecordedPageConsent(
    val consentId: String,
    val proofHash: String,
    val consents: Map<String, Boolean>,
    val isRefusal: Boolean,
)

public class PageConsentException(
    public val code: String,
    message: String,
) : Exception(message) {
    public companion object {
        public const val NOT_FOUND: String = "not_found"
        public const val REQUIRED_CONSENT_MISSING: String = "required_consent_missing"
        public const val INVALID_IDENTIFIER: String = "invalid_identifier"
        public const val CAPTCHA_FAILED: String = "captcha_failed"
        public const val DELIVERY_DISABLED: String = "delivery_disabled"
        public const val REFUSALS_NOT_RECORDED: String = "refusals_not_recorded"
        public const val IDENTITY_NOT_VERIFIED: String = "identity_not_verified"
        public const val NOTICE_NOT_OPENED: String = "notice_not_opened"
        public const val HOSTED_PAGE_REQUIRED: String = "hosted_page_required"
        public const val BROWSER_UNAVAILABLE: String = "browser_unavailable"
        public const val RATE_LIMITED: String = "rate_limited"
        public const val REFUSED: String = "refused"
        public const val SERVER: String = "server"
        public const val NETWORK: String = "network"
    }
}

/** Delivers a [PageConsent] result on the main thread. */
public interface PageConsentCallback<T> {
    public fun onSuccess(result: T)

    public fun onError(error: PageConsentException)
}

internal fun parseConsentPage(
    json: JSONObject,
    baseUrl: String,
    requestedToken: String,
): ConsentPage {
    val branding = json.objectOrNull("branding") ?: JSONObject()
    val presentation = branding.objectOrNull("presentation") ?: JSONObject()
    val content = json.objectOrNull("content") ?: JSONObject()
    val token = json.stringOrNull("token")?.takeIf { it.isNotBlank() } ?: requestedToken
    val language = json.stringOrNull("lang")?.takeIf { it.isNotBlank() } ?: "en"
    val itemsJson = if (content.has("consentItems")) content.arrayOrEmpty("consentItems") else json.arrayOrEmpty("consentItems")
    val reasons =
        buildList {
            if (json.stringOrNull("consentVariant") == "child") add(ConsentPage.REASON_CHILD_PAGE)
            if (hasKeys(json.objectOrNull("childrenStatementByLang")) || hasKeys(json.objectOrNull("disabledStatementByLang"))) {
                add(ConsentPage.REASON_GUARDIAN_GATE)
            }
            if (branding.arrayOrEmpty("fields").objects().any { it.optBoolean("required", false) }) add(ConsentPage.REASON_REQUIRED_FIELDS)
        }
    return ConsentPage(
        token = token,
        language = language,
        languages =
            json.arrayOrEmpty("languages").objects().mapNotNull {
                val code = it.stringOrNull("code")?.takeIf { c -> c.isNotBlank() } ?: return@mapNotNull null
                PageLanguage(
                    code = code,
                    name = it.stringOrNull("name") ?: code,
                    nativeName = it.stringOrNull("nativeName"),
                    isRtl = it.optBoolean("isRtl", false),
                )
            },
        isRtl = json.optBoolean("isRtl", false) || json.stringOrNull("dir") == "rtl",
        identifierType = if (json.stringOrNull("identifierType") == "phone") PageIdentifierType.PHONE else PageIdentifierType.EMAIL,
        defaultCountry = json.stringOrNull("defaultCountry")?.takeIf { it.isNotBlank() },
        companyName = branding.stringOrNull("companyName")?.takeIf { it.isNotBlank() },
        logoUrl = absoluteUrl(branding.stringOrNull("logoUrl"), baseUrl),
        brandColor = presentation.stringOrNull("brandColor")?.takeIf { it.isNotBlank() },
        intro = (content.stringOrNull("intro") ?: json.stringOrNull("intro"))?.takeIf { it.isNotBlank() },
        subtitle = content.stringOrNull("subtitle")?.takeIf { it.isNotBlank() },
        statement = content.stringOrNull("statement")?.takeIf { it.isNotBlank() },
        items =
            itemsJson.objects().mapNotNull {
                val id = it.stringOrNull("consent_item_id")?.takeIf { i -> i.isNotBlank() } ?: return@mapNotNull null
                PageConsentItem(
                    id = id,
                    label = it.stringOrNull("label") ?: "",
                    description = it.stringOrNull("description")?.takeIf { d -> d.isNotBlank() },
                    dataItems = it.arrayOrEmpty("data_items").strings(),
                    isRequired = it.optBoolean("is_required", false),
                )
            },
        noticeUrl = absoluteUrl(json.stringOrNull("noticeUrl"), baseUrl),
        requireNoticeView = presentation.optBoolean("requireNoticeView", false),
        recordRefusals = json.optBoolean("recordRefusals", false),
        requireCaptcha = json.optBoolean("requireCaptcha", false),
        labels = stringValues(content.objectOrNull("ui")),
        hostedPageUrl = hostedPageUrl(baseUrl, token, language),
        hostedPageReasons = reasons,
        identifierFieldMode =
            when (presentation.stringOrNull("identifierFieldMode")) {
                "readonly" -> PageIdentifierFieldMode.READONLY
                "hidden" -> PageIdentifierFieldMode.HIDDEN
                else -> PageIdentifierFieldMode.EDITABLE
            },
    )
}

// The server answers a language the page does not offer in English, not in the page's default, so that
// answer is asked for again in the default. A device language is followed only where the page says so.
internal fun pageLanguageFor(
    json: JSONObject,
    asked: String,
    followsAsked: Boolean,
): String? {
    val follows =
        followsAsked || json.objectOrNull("branding")?.objectOrNull("presentation")?.optBoolean("useBrowserLanguage", true) != false
    if (follows && json.stringOrNull("lang") == asked) return asked
    return json.stringOrNull("defaultLanguage")?.takeIf { it.isNotBlank() }
}

internal fun hostedPageUrl(
    baseUrl: String,
    token: String,
    language: String,
): String = "$baseUrl/portal/consent/${encodePathSegment(token)}?lang=${URLEncoder.encode(language, "UTF-8")}"

// The hosted page asks who the consent is for as soon as either statement exists in any language.
private fun hasKeys(json: JSONObject?): Boolean = json != null && json.length() > 0

private fun stringValues(json: JSONObject?): Map<String, String> {
    if (json == null) return emptyMap()
    val result = LinkedHashMap<String, String>()
    for (key in json.keys()) {
        val value = json.opt(key)
        if (value is String) result[key] = value
    }
    return result
}

internal fun absoluteUrl(
    value: String?,
    baseUrl: String,
): String? {
    val url = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true) -> url
        url.startsWith("/") && !url.startsWith("//") -> "$baseUrl$url"
        else -> null
    }
}

private val EMAIL_SHAPE = Regex("""^[^\s@]+@[^\s@]+\.[^\s@]+$""")

internal fun isValidPageIdentifier(
    type: PageIdentifierType,
    value: String,
): Boolean =
    when (type) {
        PageIdentifierType.EMAIL -> EMAIL_SHAPE.matches(value)
        PageIdentifierType.PHONE -> phoneDigits(value) != null
    }

internal fun collectBody(
    page: ConsentPage,
    identifier: String,
    phoneCountry: String?,
    consents: Map<String, Boolean>,
    refusal: Boolean,
    nonce: String,
    noticeOpenedMsAgo: Long?,
    captchaToken: String?,
    identityToken: String?,
    deviceType: String?,
): String {
    val json = JSONObject()
    json.put("token", page.token)
    if (page.identifierType == PageIdentifierType.PHONE) {
        json.put("phone", identifier)
        val country = phoneCountry?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 }
        if (!identifier.startsWith("+") && country != null) json.put("phoneCountry", country)
    } else {
        json.put("email", identifier)
    }
    json.put("consentItemConsents", consents.toJson())
    if (refusal) json.put("refusal", true)
    json.put("mode", "api")
    json.put("lang", page.language)
    json.put("nonce", nonce)
    noticeOpenedMsAgo?.let { json.put("noticeOpenedMsAgo", it) }
    captchaToken?.let { json.put("captchaToken", it) }
    identityToken?.let { json.put("identityToken", it) }
    deviceType?.let { json.put("context", JSONObject().put("deviceType", it)) }
    return json.toString()
}

// Decided on the status, errorCode and field only: the server's prose can change.
internal fun pageConsentError(
    status: Int,
    body: String,
): PageConsentException {
    val json = runCatching { JSONObject(body) }.getOrNull()
    val errorCode = json?.stringOrNull("errorCode")
    val field = json?.stringOrNull("field")
    val code =
        when {
            status == 400 && errorCode == "MISSING_REQUIRED_FIELD" && field == "consentItemConsents" ->
                PageConsentException.REQUIRED_CONSENT_MISSING
            status == 400 &&
                (errorCode == "MISSING_REQUIRED_FIELD" || errorCode == "INVALID_INPUT") &&
                (field == "email" || field == "phone") ->
                PageConsentException.INVALID_IDENTIFIER
            (status == 400 && errorCode == "CAPTCHA_FAILED") || status == 428 -> PageConsentException.CAPTCHA_FAILED
            status == 403 && errorCode == "FORBIDDEN" && field == "mode" -> PageConsentException.DELIVERY_DISABLED
            status == 403 && errorCode == "FORBIDDEN" && field == "refusal" -> PageConsentException.REFUSALS_NOT_RECORDED
            status == 403 && errorCode == "IDENTITY_NOT_VERIFIED" -> PageConsentException.IDENTITY_NOT_VERIFIED
            status == 404 -> PageConsentException.NOT_FOUND
            status == 429 -> PageConsentException.RATE_LIMITED
            status in 400..499 -> PageConsentException.REFUSED
            else -> PageConsentException.SERVER
        }
    val detail = listOfNotNull(errorCode, field?.let { "field $it" }).joinToString(", ")
    val suffix = if (detail.isEmpty()) "HTTP $status" else "HTTP $status, $detail"
    return PageConsentException(code, "ConsentIQ answered $code ($suffix)")
}

private const val NOTICE_OPEN_MAX_AGE_MS = 24 * 60 * 60 * 1000L
private const val NOTICE_OPEN_CLOCK_SKEW_MS = 60 * 1000L

// ConsentIQ drops a notice time more than a day old without refusing, so one is sent only inside that window.
internal fun noticeOpenedMsAgo(
    openedAtMillis: Long?,
    nowMillis: Long,
): Long? {
    if (openedAtMillis == null) return null
    val age = nowMillis - openedAtMillis
    return if (age < -NOTICE_OPEN_CLOCK_SKEW_MS || age > NOTICE_OPEN_MAX_AGE_MS) null else age.coerceAtLeast(0L)
}

// A page loaded before Require CAPTCHA was switched on answers 400 CAPTCHA_FAILED where others answer 428.
internal fun asksForCaptcha(response: HttpResponse): Boolean =
    response.status == 428 ||
        (response.status == 400 && runCatching { JSONObject(response.body) }.getOrNull()?.stringOrNull("errorCode") == "CAPTCHA_FAILED")
