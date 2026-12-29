package ai.iqworks.consentiq.compose

import ai.iqworks.consentiq.ConsentPage
import ai.iqworks.consentiq.DEFAULT_API_URL
import ai.iqworks.consentiq.PageConsent
import ai.iqworks.consentiq.PageConsentException
import ai.iqworks.consentiq.PageConsentItem
import ai.iqworks.consentiq.PageIdentifierType
import ai.iqworks.consentiq.RecordedPageConsent
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * A ready-made page consent form. Loads the consent page for [token] and draws its items, privacy
 * notice link, identifier field and buttons, in the page's language and brand color. A page this form
 * does not draw (a child page, the parent or guardian question, required extra fields) is opened on the
 * hosted page instead: through [onHostedPage] when given, otherwise in the system browser.
 *
 * [onError] receives every failure, including a mistyped identifier the form also shows inline. The
 * form does not scroll itself; place it in a scrolling container.
 */
@Composable
public fun PageConsentForm(
    token: String,
    apiUrl: String = DEFAULT_API_URL,
    language: String? = null,
    identifier: String? = null,
    identityToken: String? = null,
    onRecorded: (RecordedPageConsent) -> Unit = {},
    onError: (PageConsentException) -> Unit = {},
    onHostedPage: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val consent = remember(token, apiUrl, identityToken) { PageConsent(token, apiUrl, identityToken) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentOnRecorded by rememberUpdatedState(onRecorded)
    val currentOnError by rememberUpdatedState(onError)
    val currentOnHostedPage by rememberUpdatedState(onHostedPage)

    var attempt by remember(consent) { mutableIntStateOf(0) }
    var stage by remember(consent) { mutableStateOf<PageFormStage>(PageFormStage.Loading) }
    var choices by remember(consent) { mutableStateOf<Map<String, Boolean>>(emptyMap()) }
    var typed by rememberSaveable(token, identifier) { mutableStateOf(identifier.orEmpty()) }
    var noticeOpenedAt by rememberSaveable(token) { mutableStateOf<Long?>(null) }
    var submitting by remember(consent) { mutableStateOf(false) }
    var errorCode by remember(consent) { mutableStateOf<String?>(null) }

    fun openHosted(url: String) {
        val handler = currentOnHostedPage
        if (handler != null) handler(url) else openUrl(context, url)
    }

    LaunchedEffect(consent, language, attempt) {
        if (stage is PageFormStage.Recorded) return@LaunchedEffect
        stage = PageFormStage.Loading
        stage =
            try {
                val page = consent.load(language)
                if (page.requiresHostedPage) {
                    openHosted(page.hostedPageUrl)
                    PageFormStage.Hosted(page)
                } else {
                    PageFormStage.Ready(page)
                }
            } catch (e: PageConsentException) {
                currentOnError(e)
                PageFormStage.Failed(e)
            }
    }

    fun record(
        page: ConsentPage,
        refusal: Boolean,
    ) {
        if (submitting) return
        submitting = true
        errorCode = null
        scope.launch {
            try {
                val result =
                    if (refusal) {
                        consent.refuse(page, typed)
                    } else {
                        consent.submit(page, typed, pageChoices(page, choices), noticeOpenedAt)
                    }
                stage = PageFormStage.Recorded(page, result)
                currentOnRecorded(result)
            } catch (e: PageConsentException) {
                errorCode = e.code
                currentOnError(e)
            } finally {
                submitting = false
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth().padding(24.dp)) {
        when (val current = stage) {
            PageFormStage.Loading ->
                Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = PAGE_DEFAULT_BRAND)
                }
            is PageFormStage.Failed -> {
                Text(loadFailureMessage(current.error.code), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { attempt++ }, contentPadding = PaddingValues(0.dp)) {
                    Text(TRY_AGAIN, color = PAGE_DEFAULT_BRAND)
                }
            }
            is PageFormStage.Hosted ->
                PageFrame(current.page) { brand, onBrand ->
                    Header(current.page)
                    Text(HOSTED_PAGE_MESSAGE, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = { openHosted(current.page.hostedPageUrl) },
                        colors = ButtonDefaults.buttonColors(containerColor = brand, contentColor = onBrand),
                    ) {
                        Text(OPEN_HOSTED_PAGE)
                    }
                }
            is PageFormStage.Recorded ->
                PageFrame(current.page) { _, _ ->
                    val labels = current.page.labels
                    val refused = current.result.isRefusal
                    Text(
                        text = pageLabel(labels, if (refused) "refusedTitle" else "thankYou"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = pageLabel(labels, if (refused) "refusedBody" else "recordedBody"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            is PageFormStage.Ready ->
                PageFrame(current.page) { brand, onBrand ->
                    PageFormBody(
                        page = current.page,
                        brand = brand,
                        onBrand = onBrand,
                        choices = pageChoices(current.page, choices),
                        onChoice = { id, value -> choices = choices + (id to value) },
                        typed = typed,
                        onTyped = {
                            typed = it
                            if (errorCode == PageConsentException.INVALID_IDENTIFIER) errorCode = null
                        },
                        noticeOpened = noticeOpenedAt != null,
                        onOpenNotice = { url ->
                            if (noticeOpenedAt == null) noticeOpenedAt = System.currentTimeMillis()
                            if (errorCode == PageConsentException.NOTICE_NOT_OPENED) errorCode = null
                            openUrl(context, url)
                        },
                        submitting = submitting,
                        errorCode = errorCode,
                        onSubmit = { record(current.page, refusal = false) },
                        onReject = { record(current.page, refusal = true) },
                    )
                }
        }
    }
}

@Composable
private fun PageFrame(
    page: ConsentPage,
    content: @Composable (brand: Color, onBrand: Color) -> Unit,
) {
    val brand = parseHexColor(page.brandColor) ?: PAGE_DEFAULT_BRAND
    val direction = if (page.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        Column(Modifier.fillMaxWidth()) { content(brand, contentColorOn(brand)) }
    }
}

@Composable
private fun Header(page: ConsentPage) {
    val logo = rememberLogo(page.logoUrl)
    if (logo == null && page.companyName == null && page.subtitle == null) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (logo != null) {
            Image(bitmap = logo, contentDescription = page.companyName, modifier = Modifier.heightIn(max = 40.dp))
            Spacer(Modifier.width(12.dp))
        }
        Column {
            page.companyName?.let {
                Text(text = it, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            }
            page.subtitle?.let {
                Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun PageFormBody(
    page: ConsentPage,
    brand: Color,
    onBrand: Color,
    choices: Map<String, Boolean>,
    onChoice: (String, Boolean) -> Unit,
    typed: String,
    onTyped: (String) -> Unit,
    noticeOpened: Boolean,
    onOpenNotice: (String) -> Unit,
    submitting: Boolean,
    errorCode: String?,
    onSubmit: () -> Unit,
    onReject: () -> Unit,
) {
    val labels = page.labels
    val isPhone = page.identifierType == PageIdentifierType.PHONE

    Header(page)
    page.intro?.let {
        Text(text = it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
    }
    page.items.forEachIndexed { index, item ->
        ItemRow(
            item = item,
            tag = itemTag(item, labels),
            dataLabel = pageLabel(labels, "dataItems"),
            checked = choices[item.id] == true,
            brand = brand,
            onCheckedChange = { onChoice(item.id, it) },
        )
        if (index < page.items.lastIndex) HorizontalDivider()
    }
    page.statement?.let {
        Spacer(Modifier.height(12.dp))
        Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    page.noticeUrl?.let { url ->
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onOpenNotice(withLangParam(url, page.language) ?: url) }, contentPadding = PaddingValues(0.dp)) {
                Text(text = pageLabel(labels, "viewNotice"), color = brand, textDecoration = TextDecoration.Underline)
            }
            if (page.requireNoticeView && !noticeOpened) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = pageLabel(labels, "openToContinue"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    OutlinedTextField(
        value = typed,
        onValueChange = onTyped,
        modifier = Modifier.fillMaxWidth(),
        enabled = !submitting,
        singleLine = true,
        label = { Text(pageLabel(labels, if (isPhone) "phone" else "email")) },
        placeholder = { Text(pageLabel(labels, if (isPhone) "phonePlaceholder" else "emailPlaceholder")) },
        isError = errorCode == PageConsentException.INVALID_IDENTIFIER,
        keyboardOptions =
            KeyboardOptions(
                keyboardType = if (isPhone) KeyboardType.Phone else KeyboardType.Email,
                imeAction = ImeAction.Done,
            ),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = brand, focusedLabelColor = brand, cursorColor = brand),
    )
    if (errorCode != null) {
        Spacer(Modifier.height(8.dp))
        Text(
            text = pageErrorMessage(errorCode, labels, isPhone),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    Spacer(Modifier.height(16.dp))
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onSubmit,
            enabled = canSubmitPage(page, noticeOpened, submitting),
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColors(containerColor = brand, contentColor = onBrand),
        ) {
            Text(pageLabel(labels, if (submitting) "recording" else "accept"))
        }
        if (page.recordRefusals) {
            OutlinedButton(
                onClick = onReject,
                enabled = !submitting,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            ) {
                Text(pageLabel(labels, "reject"))
            }
        }
    }
}

@Composable
private fun ItemRow(
    item: PageConsentItem,
    tag: String?,
    dataLabel: String,
    checked: Boolean,
    brand: Color,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = item.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                if (tag != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(text = tag, style = MaterialTheme.typography.labelSmall, color = brand)
                }
            }
            item.description?.let {
                Text(text = it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (item.dataItems.isNotEmpty()) {
                Text(
                    text = "$dataLabel: ${item.dataItems.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = !item.isRequired,
            colors = SwitchDefaults.colors(checkedTrackColor = brand, disabledCheckedTrackColor = brand.copy(alpha = 0.5f)),
        )
    }
}

@Composable
private fun rememberLogo(url: String?): ImageBitmap? {
    var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(url) {
        if (url == null ||
            !url.startsWith("https://", ignoreCase = true) &&
            !url.startsWith("http://", ignoreCase = true)
        ) {
            return@LaunchedEffect
        }
        bitmap =
            try {
                withContext(Dispatchers.IO) { downloadLogo(url) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
    }
    return bitmap
}

// An SVG or oversized logo yields null, and the company name stands alone.
private fun downloadLogo(url: String): ImageBitmap? {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 10_000
        connection.readTimeout = 10_000
        if (connection.responseCode !in 200..299) return null
        val bytes = connection.inputStream.use { readAtMost(it, MAX_LOGO_BYTES) } ?: return null
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
    } finally {
        connection.disconnect()
    }
}

private fun readAtMost(
    input: InputStream,
    limit: Int,
): ByteArray? {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8_192)
    while (true) {
        val read = input.read(buffer)
        if (read < 0) return out.toByteArray()
        if (out.size() + read > limit) return null
        out.write(buffer, 0, read)
    }
}

internal sealed interface PageFormStage {
    data object Loading : PageFormStage

    data class Failed(
        val error: PageConsentException,
    ) : PageFormStage

    data class Hosted(
        val page: ConsentPage,
    ) : PageFormStage

    data class Ready(
        val page: ConsentPage,
    ) : PageFormStage

    data class Recorded(
        val page: ConsentPage,
        val result: RecordedPageConsent,
    ) : PageFormStage
}

// The hosted consent page's default brand color, so every delivery of one page looks the same.
internal val PAGE_DEFAULT_BRAND = Color(0xFFFF6503)

private const val MAX_LOGO_BYTES = 1_048_576
private const val TRY_AGAIN = "Try again"
private const val HOSTED_PAGE_MESSAGE = "This consent continues on the consent page."
private const val OPEN_HOSTED_PAGE = "Open consent page"

// English for a page whose server predates a label; the server's own wording always wins.
internal val PAGE_DEFAULT_LABELS: Map<String, String> =
    mapOf(
        "accept" to "Accept",
        "reject" to "Reject",
        "recording" to "Recording...",
        "email" to "Email",
        "phone" to "Phone number",
        "emailPlaceholder" to "you@example.com",
        "phonePlaceholder" to "",
        "viewNotice" to "View privacy notice",
        "openToContinue" to "Open to continue",
        "required" to "Required",
        "dataItems" to "Data",
        "thankYou" to "Thank you",
        "recordedBody" to "Your consent preferences have been recorded.",
        "refusedTitle" to "Refusal recorded",
        "refusedBody" to "We have recorded that you did not consent. You can close this page.",
        "declinedBody" to "No consent was recorded. You can close this page.",
        "errTickRequired" to "Please select all required items to continue.",
        "errOpenNotice" to "Open the privacy notice to continue.",
        "errInvalidEmail" to "Please enter a valid email address.",
        "errInvalidPhone" to "Please enter a valid phone number.",
        "errCaptcha" to "Please complete the verification to continue.",
        "errRecordFailed" to "Could not record your consent. Please try again.",
        "errNetwork" to "Network error. Please try again.",
    )

internal fun pageLabel(
    labels: Map<String, String>,
    key: String,
): String = labels[key]?.takeIf { it.isNotBlank() } ?: PAGE_DEFAULT_LABELS[key].orEmpty()

internal fun pageErrorMessage(
    code: String,
    labels: Map<String, String>,
    isPhone: Boolean,
): String =
    pageLabel(
        labels,
        when (code) {
            PageConsentException.INVALID_IDENTIFIER -> if (isPhone) "errInvalidPhone" else "errInvalidEmail"
            PageConsentException.CAPTCHA_FAILED -> "errCaptcha"
            PageConsentException.NETWORK -> "errNetwork"
            PageConsentException.NOTICE_NOT_OPENED -> "errOpenNotice"
            PageConsentException.REQUIRED_CONSENT_MISSING -> "errTickRequired"
            PageConsentException.REFUSALS_NOT_RECORDED -> "declinedBody"
            else -> "errRecordFailed"
        },
    )

internal fun loadFailureMessage(code: String): String =
    when (code) {
        PageConsentException.NETWORK -> PAGE_DEFAULT_LABELS.getValue("errNetwork")
        PageConsentException.NOT_FOUND -> "This consent form is not available."
        else -> "The consent form could not be loaded."
    }

internal fun canSubmitPage(
    page: ConsentPage,
    noticeOpened: Boolean,
    submitting: Boolean,
): Boolean = !submitting && (!page.requireNoticeView || noticeOpened)

// Required items are always on: their switch is locked.
internal fun pageChoices(
    page: ConsentPage,
    choices: Map<String, Boolean>,
): Map<String, Boolean> = page.items.associate { it.id to (it.isRequired || choices[it.id] == true) }

internal fun itemTag(
    item: PageConsentItem,
    labels: Map<String, String>,
): String? = if (item.isRequired) pageLabel(labels, "required") else labels["optional"]?.takeIf { it.isNotBlank() }

internal fun contentColorOn(color: Color): Color = if (isLightBackground(color)) Color(0xFF111827) else Color.White
