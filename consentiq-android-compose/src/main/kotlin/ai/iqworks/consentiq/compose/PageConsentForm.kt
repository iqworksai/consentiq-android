package ai.iqworks.consentiq.compose

import ai.iqworks.consentiq.ConsentPage
import ai.iqworks.consentiq.DEFAULT_API_URL
import ai.iqworks.consentiq.PageConsent
import ai.iqworks.consentiq.PageConsentException
import ai.iqworks.consentiq.PageConsentItem
import ai.iqworks.consentiq.PageIdentifierFieldMode
import ai.iqworks.consentiq.PageIdentifierType
import ai.iqworks.consentiq.RecordedPageConsent
import android.content.res.Configuration
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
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
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.Collator
import java.util.Locale

/**
 * A ready-made page consent form. Loads the consent page for [token] and draws its items, privacy
 * notice link, identifier field and buttons, in the page's language and brand color. A page this form
 * does not draw (a child page, the parent or guardian question, required extra fields) is opened on the
 * hosted page instead: through [onHostedPage] when given, otherwise in the system browser. Where no
 * browser can open the notice or the hosted page, the form shows the link and reports `browser_unavailable`.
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
    val context = LocalContext.current
    val television = isTelevisionUiMode(LocalConfiguration.current.uiMode)
    PageConsentFormContent(
        token = token,
        apiUrl = apiUrl,
        language = language,
        identifier = identifier,
        identityToken = identityToken,
        onRecorded = onRecorded,
        onError = onError,
        openHostedPage = { url ->
            if (onHostedPage != null) {
                onHostedPage(url)
                LinkOutcome.OPENED
            } else {
                openLink(television) { tryOpenUrl(context, url) }
            }
        },
        modifier = modifier,
    )
}

// openHostedPage answers whether the hosted page was opened, could not be, or is only to be shown (a TV).
@Composable
internal fun PageConsentFormContent(
    token: String,
    apiUrl: String,
    language: String?,
    identifier: String?,
    identityToken: String?,
    onRecorded: (RecordedPageConsent) -> Unit,
    onError: (PageConsentException) -> Unit,
    openHostedPage: (String) -> LinkOutcome,
    modifier: Modifier,
) {
    // rememberSaveable does not check its inputs when it restores, so after the activity is recreated for
    // another person the saved state would come back as theirs. The key makes every saved entry per person.
    key(PagePerson(token, apiUrl, identifier, identityToken)) {
        PersonForm(token, apiUrl, language, identifier, identityToken, onRecorded, onError, openHostedPage, modifier)
    }
}

// What a form's saved state belongs to. Only strings, so its hash, part of the saved state's key, is the
// same in a new process.
internal data class PagePerson(
    val token: String,
    val apiUrl: String,
    val identifier: String?,
    val identityToken: String?,
)

@Composable
private fun PersonForm(
    token: String,
    apiUrl: String,
    language: String?,
    identifier: String?,
    identityToken: String?,
    onRecorded: (RecordedPageConsent) -> Unit,
    onError: (PageConsentException) -> Unit,
    openHostedPage: (String) -> LinkOutcome,
    modifier: Modifier,
) {
    val submitter =
        rememberPageSubmitter(PagePerson(token, apiUrl, identifier, identityToken)) { PageConsent(token, apiUrl, identityToken) }
    val consent = submitter.consent
    val context = LocalContext.current
    val currentOnRecorded by rememberUpdatedState(onRecorded)
    val currentOnError by rememberUpdatedState(onError)
    val currentOpenHostedPage by rememberUpdatedState(openHostedPage)
    val television = isTelevisionUiMode(LocalConfiguration.current.uiMode)

    var attempt by remember { mutableIntStateOf(0) }
    var stage by remember { mutableStateOf<PageFormStage>(PageFormStage.Loading) }
    // Saved across activity recreation, so a recorded consent never returns to the form and the hosted
    // page opens by itself only once.
    var savedChoices by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    var savedRecorded by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var hostedOpened by rememberSaveable { mutableStateOf(false) }
    var hostedUnavailable by rememberSaveable { mutableStateOf(false) }
    var noticeUnavailable by rememberSaveable { mutableStateOf(false) }
    var typed by rememberSaveable { mutableStateOf(identifier.orEmpty()) }
    var noticeOpenedAt by rememberSaveable { mutableStateOf<Long?>(null) }
    var chosenCountry by rememberSaveable { mutableStateOf<String?>(null) }
    var errorCode by remember { mutableStateOf<String?>(null) }
    val submitting = submitter.submitting

    val choices = decodeChoices(savedChoices)
    val recorded = savedRecorded?.let(::decodeRecorded) ?: submitter.recorded

    LaunchedEffect(submitter.recorded) {
        val done = submitter.recorded
        if (done != null && savedRecorded == null) savedRecorded = encodeRecorded(done)
    }
    val outcome = submitter.undelivered
    LaunchedEffect(outcome) {
        when (outcome) {
            null -> return@LaunchedEffect
            is PageSubmitOutcome.Recorded -> currentOnRecorded(outcome.result)
            is PageSubmitOutcome.Failed -> {
                errorCode = outcome.error.code
                currentOnError(outcome.error)
            }
        }
        submitter.delivered(outcome)
    }

    fun openHosted(page: ConsentPage) {
        hostedOpened = true
        val outcome = currentOpenHostedPage(page.hostedPageUrl)
        hostedUnavailable = outcome != LinkOutcome.OPENED
        reportLink(outcome, currentOnError)
    }

    LaunchedEffect(consent, language, attempt) {
        if (recorded != null && stage is PageFormStage.Loaded) return@LaunchedEffect
        stage = PageFormStage.Loading
        val next =
            try {
                val page = consent.load(language)
                if (page.requiresHostedPage && savedRecorded == null && !hostedOpened) openHosted(page)
                PageFormStage.Loaded(page)
            } catch (e: PageConsentException) {
                if (savedRecorded == null) currentOnError(e)
                PageFormStage.Failed(e)
            }
        stage = next
    }

    fun record(
        page: ConsentPage,
        refusal: Boolean,
    ) {
        if (submitting) return
        errorCode = null
        // A notice opened more than a day ago no longer counts: Accept locks until it is opened again.
        if (!PageConsent.isNoticeOpenTimeValid(noticeOpenedAt)) noticeOpenedAt = null
        val identifierNow = typed
        val country = sentPhoneCountry(page, identifier, chosenCountry)
        val granted = pageChoices(page, choices)
        val openedAt = noticeOpenedAt
        submitter.record {
            if (refusal) {
                consent.refuse(page, identifierNow, country)
            } else {
                consent.submit(page, identifierNow, granted, openedAt, country)
            }
        }
    }

    Column(modifier = modifier.fillMaxWidth().padding(24.dp)) {
        when (val current = stage) {
            PageFormStage.Loading ->
                Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = PAGE_DEFAULT_BRAND)
                }
            is PageFormStage.Failed ->
                if (recorded != null) {
                    RecordedMessage(emptyMap(), recorded)
                } else {
                    Text(loadFailureMessage(current.error.code), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { attempt++ }, contentPadding = PaddingValues(0.dp)) {
                        Text(TRY_AGAIN, color = PAGE_DEFAULT_BRAND)
                    }
                }
            is PageFormStage.Loaded -> {
                val page = current.page
                when {
                    recorded != null -> PageFrame(page) { _, _ -> RecordedMessage(page.labels, recorded) }
                    page.requiresHostedPage ->
                        PageFrame(page) { brand, onBrand ->
                            Header(page)
                            Text(HOSTED_PAGE_MESSAGE, style = MaterialTheme.typography.bodyMedium)
                            if (hostedUnavailable) ShownLink(LINK_UNAVAILABLE, page.hostedPageUrl)
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = { openHosted(page) },
                                colors = ButtonDefaults.buttonColors(containerColor = brand, contentColor = onBrand),
                            ) {
                                Text(OPEN_HOSTED_PAGE)
                            }
                        }
                    else ->
                        PageFrame(page) { brand, onBrand ->
                            PageFormBody(
                                page = page,
                                brand = brand,
                                onBrand = onBrand,
                                choices = pageChoices(page, choices),
                                onChoice = { id, value -> savedChoices = encodeChoices(choices + (id to value)) },
                                typed = typed,
                                onTyped = {
                                    typed = it
                                    if (errorCode == PageConsentException.INVALID_IDENTIFIER) errorCode = null
                                },
                                fieldMode = identifierFieldShown(page.identifierFieldMode, identifier),
                                country = chosenCountry ?: initialPhoneCountry(page.defaultCountry),
                                onCountry = { chosenCountry = it },
                                noticeOpened = PageConsent.isNoticeOpenTimeValid(noticeOpenedAt),
                                showNoticeLink = noticeUnavailable || television,
                                television = television,
                                onOpenNotice = { url ->
                                    val outcome = openLink(television) { tryOpenUrl(context, url) }
                                    reportLink(outcome, currentOnError)
                                    val opened = outcome == LinkOutcome.OPENED
                                    noticeOpenedAt = noticeOpenedAfter(opened, noticeOpenedAt, System.currentTimeMillis())
                                    noticeUnavailable = !opened
                                    if (opened && errorCode == PageConsentException.NOTICE_NOT_OPENED) errorCode = null
                                },
                                submitting = submitting,
                                errorCode = errorCode,
                                onSubmit = { record(page, refusal = false) },
                                onReject = { record(page, refusal = true) },
                            )
                        }
                }
            }
        }
    }
}

@Composable
private fun RecordedMessage(
    labels: Map<String, String>,
    recorded: RecordedPageConsent,
) {
    val refused = recorded.isRefusal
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

// Shown where no browser could open the link, so the person can open it on another device.
@Composable
private fun ShownLink(
    message: String,
    url: String,
) {
    Spacer(Modifier.height(8.dp))
    Text(text = message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    SelectionContainer {
        Text(text = url, style = MaterialTheme.typography.bodySmall)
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
    fieldMode: PageIdentifierFieldMode,
    country: String?,
    onCountry: (String) -> Unit,
    noticeOpened: Boolean,
    showNoticeLink: Boolean,
    television: Boolean,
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
            enabled = !submitting,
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
        val noticeLink = withLangParam(url, page.language) ?: url
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (television) {
                Text(text = pageLabel(labels, "viewNotice"), style = MaterialTheme.typography.bodyMedium)
            } else {
                TextButton(onClick = { onOpenNotice(noticeLink) }, contentPadding = PaddingValues(0.dp)) {
                    Text(text = pageLabel(labels, "viewNotice"), color = brand, textDecoration = TextDecoration.Underline)
                }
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
        if (showNoticeLink) {
            ShownLink(LINK_UNAVAILABLE, noticeLink)
            // Without the notice opened here the form cannot record, so the person can finish elsewhere.
            if (page.requireNoticeView) ShownLink(FINISH_ELSEWHERE, page.hostedPageUrl)
        }
    }
    Spacer(Modifier.height(12.dp))
    if (fieldMode != PageIdentifierFieldMode.HIDDEN) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isPhone) {
                CountryPicker(selected = country, language = page.language, enabled = !submitting, onSelect = onCountry)
                Spacer(Modifier.width(8.dp))
            }
            IdentifierField(page, brand, typed, onTyped, readOnly = fieldMode == PageIdentifierFieldMode.READONLY, submitting, errorCode)
        }
    }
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
private fun RowScope.IdentifierField(
    page: ConsentPage,
    brand: Color,
    typed: String,
    onTyped: (String) -> Unit,
    readOnly: Boolean,
    submitting: Boolean,
    errorCode: String?,
) {
    val labels = page.labels
    val isPhone = page.identifierType == PageIdentifierType.PHONE
    OutlinedTextField(
        value = typed,
        onValueChange = { if (!readOnly) onTyped(it) },
        modifier = Modifier.weight(1f),
        enabled = !submitting,
        readOnly = readOnly,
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
}

@Composable
private fun CountryPicker(
    selected: String?,
    language: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    val countries = remember(language) { phoneCountries(Locale.forLanguageTag(language)) }
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = enabled, contentPadding = PaddingValues(horizontal = 12.dp)) {
            Text(selected ?: COUNTRY)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            countries.forEach { (code, name) ->
                DropdownMenuItem(
                    text = { Text("$name ($code)") },
                    onClick = {
                        onSelect(code)
                        open = false
                    },
                )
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
    enabled: Boolean,
    brand: Color,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.label,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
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
            enabled = enabled,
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

    data class Loaded(
        val page: ConsentPage,
    ) : PageFormStage
}

// The hosted consent page's default brand color, so every delivery of one page looks the same.
internal val PAGE_DEFAULT_BRAND = Color(0xFFFF6503)

private const val MAX_LOGO_BYTES = 1_048_576
private const val TRY_AGAIN = "Try again"
private const val HOSTED_PAGE_MESSAGE = "This consent continues on the consent page."
private const val OPEN_HOSTED_PAGE = "Open consent page"
private const val LINK_UNAVAILABLE = "This device cannot open the link. Open it on another device:"
private const val FINISH_ELSEWHERE = "Or give your consent on another device:"
private const val COUNTRY = "Country"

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

// Affirmative consent: every item, required ones included, starts off until the person turns it on.
internal fun pageChoices(
    page: ConsentPage,
    choices: Map<String, Boolean>,
): Map<String, Boolean> = page.items.associate { it.id to (choices[it.id] == true) }

internal fun itemTag(
    item: PageConsentItem,
    labels: Map<String, String>,
): String? {
    val tag = if (item.isRequired) labels["required"] ?: PAGE_DEFAULT_LABELS["required"] else labels["optional"]
    return tag?.takeIf { it.isNotBlank() }
}

internal fun contentColorOn(color: Color): Color = if (isLightBackground(color)) Color(0xFF111827) else Color.White

internal fun browserUnavailable(): PageConsentException =
    PageConsentException(PageConsentException.BROWSER_UNAVAILABLE, "No app on this device can open the link")

internal enum class LinkOutcome {
    OPENED,
    UNAVAILABLE,

    // A TV: shown as text for another device, never opened.
    SHOWN,
}

// Android TV ships a browser stub that accepts every web link and opens nothing, so a TV never opens one.
internal fun openLink(
    television: Boolean,
    open: () -> Boolean,
): LinkOutcome =
    when {
        television -> LinkOutcome.SHOWN
        open() -> LinkOutcome.OPENED
        else -> LinkOutcome.UNAVAILABLE
    }

internal fun reportLink(
    outcome: LinkOutcome,
    onError: (PageConsentException) -> Unit,
) {
    if (outcome == LinkOutcome.UNAVAILABLE) onError(browserUnavailable())
}

internal fun isTelevisionUiMode(uiMode: Int): Boolean = uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION

// Without an identifier from the app there is nothing to lock or hide.
internal fun identifierFieldShown(
    mode: PageIdentifierFieldMode,
    identifier: String?,
): PageIdentifierFieldMode = if (identifier.isNullOrBlank()) PageIdentifierFieldMode.EDITABLE else mode

internal fun phoneCountries(locale: Locale): List<Pair<String, String>> {
    val collator = Collator.getInstance(locale)
    return Locale
        .getISOCountries()
        .map { code ->
            code to
                Locale
                    .Builder()
                    .setRegion(code)
                    .build()
                    .getDisplayCountry(locale)
        }.sortedWith { a, b -> collator.compare(a.second, b.second) }
}

internal fun initialPhoneCountry(defaultCountry: String?): String? =
    defaultCountry?.trim()?.uppercase(Locale.ROOT)?.takeIf { it in Locale.getISOCountries() }

// Only a country the person could see and change is sent; a hidden field shows no picker.
internal fun sentPhoneCountry(
    page: ConsentPage,
    identifier: String?,
    chosen: String?,
): String? {
    if (page.identifierType != PageIdentifierType.PHONE) return null
    if (identifierFieldShown(page.identifierFieldMode, identifier) == PageIdentifierFieldMode.HIDDEN) return null
    return chosen ?: initialPhoneCountry(page.defaultCountry)
}

// The notice counts as opened only once the system has shown it; each open restarts its one-day window.
internal fun noticeOpenedAfter(
    opened: Boolean,
    previous: Long?,
    now: Long,
): Long? = if (opened) now else previous

internal fun encodeChoices(choices: Map<String, Boolean>): ArrayList<String> =
    choices.entries.mapTo(ArrayList()) { (id, granted) -> (if (granted) "1" else "0") + id }

internal fun decodeChoices(saved: List<String>): Map<String, Boolean> =
    saved.filter { it.isNotEmpty() }.associate { it.substring(1) to (it[0] == '1') }

internal fun encodeRecorded(recorded: RecordedPageConsent): ArrayList<String> =
    arrayListOf(recorded.consentId, recorded.proofHash, if (recorded.isRefusal) "1" else "0").apply {
        addAll(encodeChoices(recorded.consents))
    }

internal fun decodeRecorded(saved: List<String>): RecordedPageConsent? {
    if (saved.size < 3) return null
    return RecordedPageConsent(saved[0], saved[1], decodeChoices(saved.drop(3)), isRefusal = saved[2] == "1")
}
