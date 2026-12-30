package ai.iqworks.consentiq.compose

import ai.iqworks.consentiq.DEFAULT_API_URL
import ai.iqworks.consentiq.PageConsentException
import ai.iqworks.consentiq.RecordedPageConsent
import android.content.Context
import android.util.AttributeSet
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalConfiguration

/**
 * [PageConsentForm] as a View, for Java and XML layouts. Set the token (and anything else) with the
 * setters; the form loads once a token is set. It scrolls itself, so do not put it inside a ScrollView.
 * Host it in a ComponentActivity or AppCompatActivity.
 */
public class PageConsentFormView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
        defStyleAttr: Int = 0,
    ) : AbstractComposeView(context, attrs, defStyleAttr) {
        private var tokenState by mutableStateOf<String?>(null)
        private var apiUrlState by mutableStateOf(DEFAULT_API_URL)
        private var languageState by mutableStateOf<String?>(null)
        private var identifierState by mutableStateOf<String?>(null)
        private var identityTokenState by mutableStateOf<String?>(null)
        private var listener: Listener? = null

        public fun setToken(token: String?) {
            tokenState = token
        }

        public fun setApiUrl(apiUrl: String) {
            apiUrlState = apiUrl
        }

        public fun setLanguage(language: String?) {
            languageState = language
        }

        public fun setIdentifier(identifier: String?) {
            identifierState = identifier
        }

        public fun setIdentityToken(identityToken: String?) {
            identityTokenState = identityToken
        }

        public fun setListener(listener: Listener?) {
            this.listener = listener
        }

        @Composable
        override fun Content() {
            val token = tokenState ?: return
            val television = isTelevisionUiMode(LocalConfiguration.current.uiMode)
            PageConsentFormContent(
                token = token,
                apiUrl = apiUrlState,
                language = languageState,
                identifier = identifierState,
                identityToken = identityTokenState,
                onRecorded = { listener?.onRecorded(it) },
                onError = { listener?.onError(it) },
                openHostedPage = { url ->
                    if (listener?.onHostedPage(url) == true) LinkOutcome.OPENED else openLink(television) { tryOpenUrl(context, url) }
                },
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        }

        public interface Listener {
            public fun onRecorded(result: RecordedPageConsent)

            public fun onError(error: PageConsentException) {}

            /** Return true when the app opened [url] itself; false opens it in the system browser. */
            public fun onHostedPage(url: String): Boolean = false
        }
    }
