package ai.iqworks.consentiq

public const val DEFAULT_API_URL: String = "https://consent.iqworks.ai"

public val DEFAULT_CONSENT: Map<String, Boolean> =
    mapOf(
        "necessary" to true,
        "analytics" to false,
        "marketing" to false,
        "preferences" to false,
        "social" to false,
    )

public data class PropertyConfig(
    val property: PropertyInfo,
    val banner: BannerConfig,
    val categories: List<CategoryInfo>,
    val marketingChannels: List<MarketingChannelInfo>,
    val geoRules: List<GeoRule>,
    val resolvedRegulation: String?,
    val privacyNotices: List<PrivacyNoticeInfo>,
    val formConsentSources: List<FormConsentSource>,
    val privacyNoticeUrl: String?,
    val requireCaptcha: Boolean,
    val turnstileSiteKey: String?,
    val autoBlock: Boolean,
    val translations: Map<String, TranslationSet>,
    val labels: Map<String, BannerLabels>,
    val rtl: List<String>,
    val tcf: TcfSettings? = null,
    // Require CAPTCHA is on and ConsentIQ can verify this app's proof in its place. Absent from older servers.
    val captchaProofAccepted: Boolean = false,
) {
    public fun labelsFor(language: String): BannerLabels? = labels[language] ?: labels[baseTag(language)] ?: labels["en"]

    public fun translationsFor(language: String): TranslationSet? =
        translations[language] ?: translations[baseTag(language)] ?: translations["en"]

    public fun isRtl(language: String): Boolean = rtl.contains(baseTag(language))
}

internal fun baseTag(language: String): String = language.substringBefore('-').lowercase()

public data class PropertyInfo(
    val id: String,
    val name: String,
    val identifier: String,
    val platform: String,
    val defaultLanguage: String?,
    val supportedLanguages: List<String>,
)

public data class BannerConfig(
    val position: String?,
    val layout: String?,
    val theme: String?,
    val showLogo: Boolean,
    val logoUrl: String?,
    val primaryColor: String?,
    val cornerStyle: String?,
    val showCookieIcon: Boolean,
    val cookieIconUrl: String?,
    val overlay: Boolean,
    val noticeUrl: String?,
    val bannerBgColor: String? = null,
    val bannerTextColor: String? = null,
    // The version of the notice the banner links, which a resent decision carries.
    val noticeVersion: Int? = null,
)

public data class CategoryInfo(
    val code: String,
    val enabled: Boolean,
    val defaultState: Boolean,
    val name: String,
    val description: String?,
    val isRequired: Boolean,
)

public data class MarketingChannelInfo(
    val code: String,
    val name: String,
    val description: String?,
    val requiresDoubleOptin: Boolean,
)

public data class GeoRule(
    val countries: List<String>,
    val regulation: String,
    val requireExplicitConsent: Boolean,
)

public data class PrivacyNoticeInfo(
    val id: String,
    val name: String,
    val contentTranslations: Map<String, String>,
    val noticeType: String?,
    val version: Int?,
)

public data class FormConsentSource(
    val selector: String?,
    val isAutoResolved: Boolean,
    val privacyNotice: FormConsentNotice,
)

public data class FormConsentNotice(
    val id: String,
    val name: String,
    val type: String?,
)

public data class TranslationSet(
    val bannerDescription: String?,
    val categories: Map<String, CategoryTranslation>,
    // The tags on a required and on any other category. Blank shows none; null from an older server.
    val essentialLabel: String? = null,
    val nonEssentialLabel: String? = null,
)

public data class CategoryTranslation(
    val title: String,
    val description: String,
)

public data class BannerLabels(
    val title: String,
    val acceptAll: String,
    val acceptRequired: String,
    val reject: String,
    val customize: String,
    val save: String,
    val preferencesTitle: String,
    val viewNotice: String,
)

public data class TcfSettings(
    val enabled: Boolean,
    val gdprApplies: Boolean,
    val vendorIds: List<Int>,
    val publisherCountryCode: String?,
    val publisherRestrictions: List<TcfPublisherRestriction>,
    val repromptMonths: Int?,
    val tcfPolicyVersion: Int?,
    val cmpId: Int,
    val cmpVersion: Int?,
    val vendorListUrl: String?,
)

public data class TcfPublisherRestriction(
    val purposeId: Int,
    val restrictionType: Int,
    val vendorIds: List<Int>,
)

public data class SavedConsent(
    val id: String,
    val cookieConsents: Map<String, Boolean>,
    val marketingConsents: Map<String, Boolean>,
    val consentedAt: String,
    val expiresAt: String?,
    val regulationApplied: String?,
    val consentVersion: String?,
)

public data class ConsentLookup(
    val consent: SavedConsent?,
    val expired: Boolean,
)

public data class ConsentSubmission(
    val subjectId: String,
    val subjectType: String? = null,
    val cookieConsents: Map<String, Boolean>? = null,
    val marketingConsents: Map<String, Boolean>? = null,
    val geoCountry: String? = null,
    val geoRegion: String? = null,
    val geoSource: String? = null,
    val consentMethod: String = "sdk",
    val consentVersion: String? = null,
    val captchaToken: String? = null,
    val identityToken: String? = null,
    // "site" for a subject id the app chose, so the server keeps it apart from SDK-generated ids.
    val subjectSource: String? = null,
    // The notice version a resent decision was made under; ConsentIQ refuses it once the notice changed.
    val noticeVersion: Int? = null,
    // Left null, the client fills in the device type ConsentIQ.init detected.
    val context: ConsentContext? = null,
)

/** What the app reports about the device a consent was given on. */
public data class ConsentContext(
    // One of DEVICE_TYPE_MOBILE, DEVICE_TYPE_TABLET or DEVICE_TYPE_TV.
    val deviceType: String? = null,
)

public data class SubmitResult(
    val success: Boolean,
    val consentId: String,
    val proofHash: String,
)

public data class VerifyResult(
    val verified: Boolean,
    val status: String?,
    val statusMessage: String?,
    val consent: VerifiedConsent?,
)

public data class VerifiedConsent(
    val id: String,
    val consentedAt: String,
    val proofHash: String?,
    val expiresAt: String?,
    val regulationApplied: String?,
    val consentMethod: String?,
)

public data class AcceptInfo(
    val scope: String,
    val consent: Map<String, Boolean>,
)

public data class RejectInfo(
    val consent: Map<String, Boolean>,
)

public data class SaveInfo(
    val consent: Map<String, Boolean>,
)

public data class ErrorInfo(
    val code: String,
    val message: String?,
)

public class ConsentIQException
    @JvmOverloads
    constructor(
        message: String,
        public val status: Int,
        // The server's stable errorCode, such as CAPTCHA_FAILED; null when the answer carried none.
        public val errorCode: String? = null,
    ) : Exception(message)
