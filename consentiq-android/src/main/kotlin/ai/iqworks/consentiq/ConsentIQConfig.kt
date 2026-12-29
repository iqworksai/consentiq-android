package ai.iqworks.consentiq

import java.util.function.BiConsumer
import java.util.function.Consumer

public data class ConsentIQConfig(
    val propertyKey: String,
    val apiUrl: String = DEFAULT_API_URL,
    val subjectId: String? = null,
    val autoGenerateSubjectId: Boolean = true,
    val autoShow: Boolean = true,
    val language: String? = null,
    val debug: Boolean = false,
    // Your server's signature for this person, sent unread with every submission for the subjectId you supply.
    val identityToken: String? = null,
    // Only for an app also distributed outside Google Play; a Play app needs no project number.
    val playIntegrityCloudProjectNumber: Long? = null,
    val onConsentChange: ((consent: Map<String, Boolean>, marketing: Map<String, Boolean>) -> Unit)? = null,
    val onOpen: (() -> Unit)? = null,
    val onAccept: ((AcceptInfo) -> Unit)? = null,
    val onReject: ((RejectInfo) -> Unit)? = null,
    val onSave: ((SaveInfo) -> Unit)? = null,
    val onClose: (() -> Unit)? = null,
    val onError: ((ErrorInfo) -> Unit)? = null,
) {
    /** Builds a [ConsentIQConfig] from Java, where every constructor argument would otherwise be needed. */
    public class Builder(
        private val propertyKey: String,
    ) {
        private var apiUrl: String = DEFAULT_API_URL
        private var subjectId: String? = null
        private var autoGenerateSubjectId: Boolean = true
        private var autoShow: Boolean = true
        private var language: String? = null
        private var debug: Boolean = false
        private var identityToken: String? = null
        private var playIntegrityCloudProjectNumber: Long? = null
        private var onConsentChange: ((Map<String, Boolean>, Map<String, Boolean>) -> Unit)? = null
        private var onOpen: (() -> Unit)? = null
        private var onAccept: ((AcceptInfo) -> Unit)? = null
        private var onReject: ((RejectInfo) -> Unit)? = null
        private var onSave: ((SaveInfo) -> Unit)? = null
        private var onClose: (() -> Unit)? = null
        private var onError: ((ErrorInfo) -> Unit)? = null

        public fun apiUrl(value: String): Builder = apply { apiUrl = value }

        public fun subjectId(value: String?): Builder = apply { subjectId = value }

        public fun autoGenerateSubjectId(value: Boolean): Builder = apply { autoGenerateSubjectId = value }

        public fun autoShow(value: Boolean): Builder = apply { autoShow = value }

        public fun language(value: String?): Builder = apply { language = value }

        public fun debug(value: Boolean): Builder = apply { debug = value }

        public fun identityToken(value: String?): Builder = apply { identityToken = value }

        public fun playIntegrityCloudProjectNumber(value: Long?): Builder = apply { playIntegrityCloudProjectNumber = value }

        public fun onConsentChange(listener: BiConsumer<Map<String, Boolean>, Map<String, Boolean>>?): Builder =
            apply { onConsentChange = listener?.let { { consent, marketing -> it.accept(consent, marketing) } } }

        public fun onOpen(listener: Runnable?): Builder = apply { onOpen = listener?.let { { it.run() } } }

        public fun onAccept(listener: Consumer<AcceptInfo>?): Builder = apply { onAccept = listener?.let { { info -> it.accept(info) } } }

        public fun onReject(listener: Consumer<RejectInfo>?): Builder = apply { onReject = listener?.let { { info -> it.accept(info) } } }

        public fun onSave(listener: Consumer<SaveInfo>?): Builder = apply { onSave = listener?.let { { info -> it.accept(info) } } }

        public fun onClose(listener: Runnable?): Builder = apply { onClose = listener?.let { { it.run() } } }

        public fun onError(listener: Consumer<ErrorInfo>?): Builder = apply { onError = listener?.let { { info -> it.accept(info) } } }

        public fun build(): ConsentIQConfig =
            ConsentIQConfig(
                propertyKey = propertyKey,
                apiUrl = apiUrl,
                subjectId = subjectId,
                autoGenerateSubjectId = autoGenerateSubjectId,
                autoShow = autoShow,
                language = language,
                debug = debug,
                identityToken = identityToken,
                playIntegrityCloudProjectNumber = playIntegrityCloudProjectNumber,
                onConsentChange = onConsentChange,
                onOpen = onOpen,
                onAccept = onAccept,
                onReject = onReject,
                onSave = onSave,
                onClose = onClose,
                onError = onError,
            )
    }

    public companion object {
        @JvmStatic
        public fun builder(propertyKey: String): Builder = Builder(propertyKey)
    }
}

internal const val SITE_SUBJECT_SOURCE = "site"

// ConsentIQ refuses a subject id containing ':', which would let it pose as an id of another kind.
internal fun isValidSubjectId(subjectId: String): Boolean = ':' !in subjectId

internal const val INVALID_SUBJECT_ID_ERROR = "invalid_subject_id"
internal const val INVALID_SUBJECT_ID_MESSAGE = "ConsentIQ subjectId may not contain ':'"

internal const val CONFIG_LOAD_FAILED_ERROR = "config_load_failed"

public data class ConsentIQState(
    val consent: Map<String, Boolean> = DEFAULT_CONSENT,
    val marketingConsent: Map<String, Boolean> = emptyMap(),
    val config: PropertyConfig? = null,
    val isLoading: Boolean = true,
    val isSheetVisible: Boolean = false,
    val language: String = "en",
    val regulation: String? = null,
    val isTcfActive: Boolean = false,
) {
    public fun hasConsent(category: String): Boolean = consent[category] == true

    public fun hasMarketingConsent(channel: String): Boolean = marketingConsent[channel] == true
}
