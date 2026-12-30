# ConsentIQ Android SDK

The Android SDK for [ConsentIQ](https://consent.iqworks.ai), the IQWorks consent management platform. It fetches your property's configuration, shows a consent sheet on first launch, records the visitor's choices against a pseudonymous subject id, and lets your app gate features on consent.

Two artifacts are published to Maven Central:

- `ai.iqworks:consentiq-android`: the client, models, storage and state machine. Depends on `kotlinx-coroutines-android` and `androidx.webkit`.
- `ai.iqworks:consentiq-android-compose`: a Jetpack Compose `ConsentSheet`, `ConsentGate` and `PageConsentForm` on top of the core. Pulls the core in transitively.

Requirements: minSdk 24, Kotlin 2.x, Jetpack Compose with Material 3 for the Compose module.

Runs on phones, tablets, Android TV, Google TV and Fire TV. The TCF screens work with a TV remote: its Back button steps back a screen, and closes them from the first (with a current ConsentIQ server; an older one closes them from any screen).

## Install

With Compose (recommended):

```kotlin
dependencies {
    implementation("ai.iqworks:consentiq-android-compose:1.3.0")
}
```

Core only, if you render your own consent UI:

```kotlin
dependencies {
    implementation("ai.iqworks:consentiq-android:1.3.0")
}
```

The core declares the `INTERNET` permission in its manifest, so nothing else is needed.

## Quick start

1. In the ConsentIQ dashboard, create a property with platform "Android" and copy its public key.
2. Initialize the SDK once in your `Application`:

```kotlin
import ai.iqworks.consentiq.ConsentIQ
import ai.iqworks.consentiq.ConsentIQConfig

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        ConsentIQ.init(
            this,
            ConsentIQConfig(
                propertyKey = "YOUR_ANDROID_PROPERTY_KEY",
                onConsentChange = { consent, marketing -> analytics.setEnabled(consent["analytics"] == true) },
            ),
        )
    }
}
```

From Java, build the config with `ConsentIQConfig.builder`, which takes the property key and leaves every option you do not set at its default:

```java
ConsentIQ.INSTANCE.init(this, ConsentIQConfig.builder("YOUR_ANDROID_PROPERTY_KEY")
        .debug(BuildConfig.DEBUG)
        .onConsentChange((consent, marketing) -> analytics.setEnabled(Boolean.TRUE.equals(consent.get("analytics"))))
        .build());
```

3. Place `ConsentSheet()` somewhere near the root of your Compose tree. It renders a Material 3 modal bottom sheet whenever the SDK asks for consent and stays out of the way otherwise:

```kotlin
import ai.iqworks.consentiq.compose.ConsentGate
import ai.iqworks.consentiq.compose.ConsentSheet

setContent {
    MaterialTheme {
        MyApp()
        ConsentSheet()
    }
}

@Composable
fun AnalyticsBanner() {
    ConsentGate(category = "analytics") {
        Text("Analytics is on")
    }
}
```

4. Reopen the sheet from a settings screen with `ConsentIQ.showSheet()`.

On the first launch the SDK generates a subject id, loads the property configuration, finds no consent, and shows the sheet. On later launches it restores the consent stored on the server (or the local cache when the device is offline) and shows nothing.

The `example/` module is a complete app wired this way. It also installs on Android TV, Google TV and Fire TV, with a launcher banner.

## One property per platform

A ConsentIQ property belongs to exactly one platform. If you ship the same product on Android and iOS, create two properties in the dashboard, one per platform, and give each app its own key: this SDK takes the Android key, and the [ConsentIQ iOS SDK](https://github.com/iqworksai/consentiq-ios) takes the iOS key. Do not share one key across platforms; consent records, regulations and reports are kept per property.

## API summary

Everything is reached through the `ConsentIQ` singleton.

State is exposed as `ConsentIQ.state: StateFlow<ConsentIQState>` with these fields:

| Field | Meaning |
| --- | --- |
| `consent` | Map of category code to granted, for example `{"necessary": true, "analytics": false}` |
| `marketingConsent` | Map of marketing channel code to granted, for example `{"email": true}` |
| `config` | The property configuration once loaded, otherwise `null` |
| `isLoading` | `true` until initialization finishes, successfully or not |
| `isSheetVisible` | Whether the consent sheet should be shown |
| `language` | The language used for the sheet |
| `regulation` | The regulation the server resolved for this visitor, for example `DPDPA`, `GDPR` or `null` |
| `isTcfActive` | `true` when the IAB TCF screens replace the sheet for this visitor. See [IAB TCF](#iab-tcf) |

Operations:

| Call | What it does |
| --- | --- |
| `init(context, config)` | Starts the SDK. Calling it again with an equal config is a no-op |
| `hasConsent(category)` | `true` when the category is granted |
| `hasMarketingConsent(channel)` | `true` when the marketing channel is granted |
| `acceptAll()` | Grants every enabled category, closes the sheet, records the consent |
| `rejectAll()` | Grants only required categories, closes the sheet, records the consent |
| `savePreferences(map)` | Records a custom selection from the sheet's category list |
| `updateConsent(partial)` | Merges changes into the consent map and records them |
| `updateMarketingConsent(partial)` | Merges changes into the marketing map and records them |
| `showSheet()` | Opens the sheet and fires `onOpen`. When TCF is active, opens the TCF screens instead |
| `showTcfPreferences()` | Re-opens the TCF screens. Returns `false`, and does nothing, when TCF is not active |
| `hideSheet()` | Closes the sheet from your code. Fires nothing |
| `dismissSheet()` | Closes the sheet on behalf of the visitor (back button, swipe). Fires `onClose` |
| `resetConsent()` | Clears the consent map, the cache, any decision waiting to be resent and the subject id, then generates a fresh subject id |
| `subjectId` | The subject id in use, or `null` before initialization |

`acceptAll`, `rejectAll`, `savePreferences`, `updateConsent` and `updateMarketingConsent` are `suspend` functions. Each has a fire-and-forget twin with an `Async` suffix (`acceptAllAsync()` and so on) that launches on the main thread and returns the `Job`.

Every write updates the state and the local cache first, then posts the consent to ConsentIQ, and calls `onConsentChange` once it is recorded. The local cache belongs to the subject id it was written for; another subject never inherits it. When the post gets no answer, a `5xx`, `429 Too many requests` or a challenge left unanswered, the decision is kept and sent once more on each of the next launches, without a captcha, until it is recorded, three attempts have been made, seven days have passed, or the banner's notice or categories changed. It carries the notice version it was made under. A `400`, `403`, `404`, `409` or `422` answer, or any failure on a property that requires a captcha on every submit, is final: the decision and its local cache are dropped, `onError` fires with code `consent_refused`, and the next launch asks again with nothing granted rather than restoring an older choice. A decision is resent only for the same subject id, property and API URL, a newer decision replaces it, and a newer record on ConsentIQ for that person wins over it. A restore refused with `403` drops the local cache too, fires `onError` and shows the sheet.

`ConsentIQConfig` fields:

| Field | Default | Meaning |
| --- | --- | --- |
| `propertyKey` | required | The property's public key |
| `apiUrl` | `https://consent.iqworks.ai` | ConsentIQ base URL |
| `subjectId` | `null` | Supply your own subject id instead of a generated one. It must be random and unguessable, never an account number, email address or phone number: the consent lookup needs only the property key, which ships in your app. It may not contain `:`; such an id fires `onError` with code `invalid_subject_id`, and the SDK keeps consent local. The SDK marks it as yours (`subjectSource: "site"`), so ConsentIQ keeps it apart from generated ids. Its stored consent is restored only with `identityToken`; without one the SDK relies on the copy on the device |
| `autoGenerateSubjectId` | `true` | Generate and persist a UUID when no subject id is supplied |
| `autoShow` | `true` | Show the sheet automatically when no consent is found |
| `language` | `null` | Force a language; otherwise the property's default language, then `en` |
| `debug` | `false` | Log request details to Logcat under the `ConsentIQ` tag. Turn it on in debug builds only |
| `playIntegrityCloudProjectNumber` | `null` | Only for an app also distributed outside Google Play: the Google Cloud project number linked to it. A Play app needs none, see Limitations |
| `identityToken` | `null` | Your server's signature for this person, sent with every submit for the `subjectId` you supply (never with a generated id, which it cannot match). ConsentIQ verifies it and marks the record verified by your organization. Sign on your server, never in the app. `FormConsent` takes the same parameter, plus `identityFor`: the identifier it was signed for. When the subject id is that identifier written differently (an email's case, a phone's spacing) the signed form is sent, and any other subject goes unsigned |

With `autoShow = false` and TCF active, the TCF screens also wait for `showSheet()`. `IABTCF_gdprApplies` is still written at start-up; whether a stored TC string is out of date is checked when the screens next open.

Marketing forms: `FormConsent` mirrors the marketing form helper in the web SDKs. It holds a map of channels (default `email`, `sms`, `whatsapp`, `push`), exposes `toggleChannel`, `setChannel`, `reset` and a `suspend fun submit()` that posts the selection with `subjectType = "user"` and `consentMethod = "form"`.

Each submit reports the device type as `context.deviceType`, detected at `init`: `tv` when the system is in television mode (Android TV, Google TV, Fire TV), `tablet` for a smallest screen width of 600dp or more, otherwise `mobile`. The in-app TCF page receives it too and sends it with the TCF consent it records. `FormConsent` sends it as well when created after `init`; a `deviceType` you set on the `ConsentSubmission` yourself is kept.

Lower level: `ConsentIQApiClient` wraps the four public endpoints (`getConfig`, `getConsent`, `submitConsent`, `verifyConsent`) and accepts a custom `HttpExecutor` for testing.

## Page consent

Page consent is a named person (an email address or phone number) agreeing to a consent page's items under its privacy notice, as on ConsentIQ's hosted consent page. Cookie consent, above, is the anonymous category choice; the two are independent. Attach the consent page to your Android property in the dashboard and copy its token.

Call `ConsentIQ.init` first: when ConsentIQ asks for a captcha, it is drawn in the web view `init` sets up, and each submit carries the same Play Integrity proof and device type as cookie consent. Without `init`, a page that needs a captcha fails with `captcha_failed`. On a page with Require CAPTCHA on, the captcha is solved before the first post, except with an `identityToken`, which ConsentIQ accepts without one. Any post sent without a captcha that ConsentIQ answers with `428` or `400 CAPTCHA_FAILED` (a page loaded just before Require CAPTCHA was turned on) gets one captcha and is sent once more with the same nonce.

### Ready-made form

`PageConsentForm` (Compose) loads the page and draws the company name and logo, the intro, each item with a switch tagged with the page's own required or optional label, the statement, the privacy notice link, the email or phone field (with a country picker on a phone page), Accept, and Reject when the page records refusals. Every word comes from the page in its language, right-to-left where the language is, with the page's brand color. Once recorded it shows the page's thank-you text.

- Nothing is pre-granted, required items included: every switch starts off, and Accept with a required item off shows the page's `errTickRequired` text and sends nothing. The switches and buttons are locked while a submit is in flight, so the screen always shows the choice being recorded.
- On a phone page the country picker starts at the page's `defaultCountry` (the visitor's IP country) and can be changed; the chosen country goes as `phoneCountry` only for a number typed without `+`.
- An `identifier` you pass is shown locked or not shown at all when the page's identifier field mode is read-only or hidden; without one the field is always editable.
- Choices, the notice open time and a recorded consent are kept across rotation and activity recreation, so a recorded consent never returns to the form. A submit in flight belongs to a ViewModel, not to the activity, so rotating while it is sent neither cancels it nor shows the form again for a second consent. A form closed and opened again (in a dialog, a bottom sheet or an `if`) starts fresh, and a submit still in flight when its form closed is not shown in the next one. A different `token`, `apiUrl`, `identifier` or `identityToken` starts the form over for the new person, also when the activity is recreated for that person (after a profile switch the system killed the app for, say), so one person never sees another's choices or thank-you text; a different `language` keeps the choices.

```kotlin
PageConsentForm(
    token = "YOUR_CONSENT_PAGE_TOKEN",
    language = "hi",                   // optional: see the language rule under Headless
    identifier = "person@example.com", // optional: prefills the field
    onRecorded = { recorded -> Log.i("App", "Consent ${recorded.consentId}") },
    onError = { error -> Log.w("App", "Page consent: ${error.code}") },
)
```

The form does not scroll itself; put it in a scrolling container. `onError` receives every failure, including a mistyped identifier, which the form also shows inline in the page's wording.

From Java or an XML layout, use `PageConsentFormView` (it scrolls itself, so not inside a `ScrollView`; host it in a `ComponentActivity` or `AppCompatActivity`):

```java
PageConsentFormView form = new PageConsentFormView(this);
form.setToken("YOUR_CONSENT_PAGE_TOKEN");
form.setListener(new PageConsentFormView.Listener() {
    @Override
    public void onRecorded(RecordedPageConsent result) {
        Log.i("App", "Consent " + result.getConsentId());
    }
});
setContentView(form);
```

`setApiUrl`, `setLanguage`, `setIdentifier` and `setIdentityToken` set the rest; the listener's `onError` and `onHostedPage` are optional.

### Headless

`PageConsent` gives you the page and records the decision, for an app that draws its own form:

```kotlin
val consent = PageConsent(token = "YOUR_CONSENT_PAGE_TOKEN")
val page = consent.load()          // or load("hi")
if (page.requiresHostedPage) {
    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page.hostedPageUrl)))
    return
}
// Draw page.items; open page.noticeUrl and keep the time it was opened.
val recorded =
    consent.submit(
        page,
        identifier = "person@example.com",
        consents = mapOf(page.items[0].id to true),
        noticeOpenedAtMillis = noticeOpenedAt,
    )
```

`ConsentPage` carries what a form needs: `items` (`id`, `label`, `description`, `dataItems`, `isRequired`), `identifierType` (`EMAIL` or `PHONE`), `defaultCountry`, `companyName`, `logoUrl`, `brandColor`, `intro`, `subtitle`, `statement`, `noticeUrl` (absolute), `requireNoticeView`, `recordRefusals`, `requireCaptcha`, `language`, `languages`, `isRtl`, and `labels`, every string the hosted page shows (`accept`, `reject`, `email`, `phone`, `emailPlaceholder`, `errInvalidEmail`, `thankYou` and the rest), already in `language`.

`load` asks for a language by its base code (`hi-IN` asks for `hi`): the one you name, or else the device's language when the page follows the device. When the page does not offer that language, or does not follow the device and you named none, the page is loaded in its default language.

`submit` sends every item: those you leave out of `consents` as not granted. `refuse(page, identifier)` records a refusal, every item off, and only on a page with `recordRefusals`; on any other page Reject records nothing, so close the form instead. A phone number is sent as typed, with `phoneCountry` (an ISO 3166 alpha-2 code) when it has no `+`. `submit` and `refuse` take `phoneCountry` and default it to the page's `defaultCountry`, the visitor's IP country; ConsentIQ reads it before your organization's country, so show the person the country you send.

From Java, `loadAsync`, `submitAsync` and `refuseAsync` take a `PageConsentCallback` and answer on the main thread:

```java
PageConsent consent = new PageConsent("YOUR_CONSENT_PAGE_TOKEN");
consent.loadAsync(new PageConsentCallback<ConsentPage>() {
    @Override
    public void onSuccess(ConsentPage page) {
        // draw the form
    }

    @Override
    public void onError(PageConsentException error) {
        Log.w("App", error.getCode());
    }
});
```

### The privacy notice

When a page has "require the privacy notice to be opened" on (`requireNoticeView`), ConsentIQ does not check it for an app, so the SDK does: `submit` without `noticeOpenedAtMillis`, or with one more than a day old or more than a minute in the future, fails with `notice_not_opened`, since ConsentIQ keeps an open time only within a day. `PageConsent.isNoticeOpenTimeValid(openedAtMillis)` says whether a time still counts. The form keeps Accept off until the notice link has been opened, takes the open time only once the system has opened the link, takes it afresh on every open, and on Accept forgets a time that has aged past a day, so the person opens the notice again. On a page that does not require it, a time outside that window is not sent. On a TV (television mode: Android TV, Google TV, Fire TV) the form never opens a link, since Android TV's browser stub accepts every web link and opens nothing: it shows the notice link as text to open on a phone, never counts that as opening the notice, and on a page that requires the notice also shows the hosted page's link, so the person reads the notice and consents on their phone. Elsewhere, where nothing can open the link, the notice stays unopened, the form shows the link as selectable text to open on another device (and, on a page that requires the notice, the hosted page's link to give consent there), and `onError` receives `browser_unavailable`. Pass the time the person opened the notice, from `System.currentTimeMillis()`; it is recorded as how long before the consent the notice was opened.

### Pages that open on the hosted page

This version draws adult consent for the page's email or phone. Where a page needs more, `requiresHostedPage` is true, `hostedPageReasons` says why, and `hostedPageUrl` is the hosted page in the loaded language. `PageConsentForm` opens it once by itself in the system browser, or hands it to `onHostedPage` when you pass one, and offers a button to open it again. On a TV the form never opens it and shows the link as text instead. Where no browser can open it, the form shows the link as selectable text and `onError` receives `browser_unavailable`; `submit` and `refuse` refuse such a page with `hosted_page_required`, so your own form cannot record adult consent on it.

| Reason | When |
| --- | --- |
| `child_page` | The page is a child consent page |
| `guardian_gate` | The page's notice has a statement for children or for a person with a disability: the hosted page asks who the consent is for, and a parent or guardian may need to verify |
| `required_fields` | The page asks for a required extra field. Optional extra fields are not shown and not sent |

### Errors

Every failure is a `PageConsentException` whose `code` is stable; its `message` is for logs.

| Code | When |
| --- | --- |
| `not_found` | No active consent page has this token |
| `invalid_identifier` | The email or phone is not valid (checked before sending, and by ConsentIQ) |
| `required_consent_missing` | A required item was not granted |
| `notice_not_opened` | The page requires the notice to be opened and `noticeOpenedAtMillis` was not given, or is more than a day old or in the future |
| `captcha_failed` | A captcha was needed and not completed, or could not be shown because `ConsentIQ.init` was not called |
| `delivery_disabled` | Embedded delivery is off for this page |
| `refusals_not_recorded` | `refuse` on a page that does not record refusals |
| `identity_not_verified` | ConsentIQ requires a verified identity for this person |
| `rate_limited` | Too many submits; try again later |
| `hosted_page_required` | `submit` or `refuse` on a page that must open on the hosted page |
| `browser_unavailable` | The form could not open the notice or the hosted page (no browser on the device); the link is shown instead |
| `refused` | Any other refusal |
| `server` | A server error or an answer the SDK could not read |
| `network` | No answer |

Nothing is queued or resent: the person is still on the form and can submit again. `identityToken` (on `PageConsent` and `PageConsentForm`) passes your server's signature for the identifier through unchanged, as for cookie consent.

## Callbacks

All callbacks are optional fields on `ConsentIQConfig` and run on the thread that performed the operation (the main thread for the sheet and the `Async` variants).

| Callback | When |
| --- | --- |
| `onConsentChange(consent, marketing)` | After a consent write is recorded on the server |
| `onOpen()` | The sheet opened, automatically or through `showSheet()` |
| `onAccept(AcceptInfo)` | The visitor accepted all. `scope` is always `"all"` |
| `onReject(RejectInfo)` | The visitor rejected all optional categories |
| `onSave(SaveInfo)` | The visitor saved a custom selection |
| `onClose()` | The visitor backed out without answering. Never fires on accept, reject, save or `hideSheet()` |
| `onError(ErrorInfo)` | Something the SDK could not do, with a stable `code` and a `message`. The TCF screens report `tcf-unsupported`, `tcf-unavailable`, `tcf-timeout`, `tcf-load-failed` and `tcf-page-error`; a decision ConsentIQ refused for good (`400`, `403`, `404`, `409`, `422`, or any failure under Require CAPTCHA) or a restore refused with `403` reports `consent_refused` with the server's message; a supplied subject id containing `:` reports `invalid_subject_id`; a property config that could not be fetched (offline, DNS, a server error) reports `config_load_failed` with the reason |

## IAB TCF

When TCF is on for the property in the ConsentIQ dashboard, the SDK acts as the app's IAB TCF CMP:

- At start-up it writes `IABTCF_CmpSdkID` and `IABTCF_CmpSdkVersion` to the app's default `SharedPreferences` (`<package>_preferences`, the file `PreferenceManager.getDefaultSharedPreferences` returns), where vendor SDKs read them.
- Where GDPR does not apply to the visitor, it writes `IABTCF_gdprApplies = 0` and the category sheet runs as usual.
- Otherwise ConsentIQ's TCF screens replace the sheet. The SDK loads them in a hidden web view from your `apiUrl` and shows them full-screen only when the visitor has to answer: first launch, a changed vendor list or policy version, or the re-prompt period running out. On a decision it writes every `IABTCF_*` key (numbers as `Int`, strings as `String`), removes `IABTCF_PublisherRestrictions{1..11}` keys and Google's Additional Consent string `IABTCF_AddtlConsent` when the decision no longer has them, and applies the category choices to `state` and the callbacks. The screens record the consent with ConsentIQ themselves, so the SDK does not submit it again.
- System back first steps back one screen inside the TCF screens, as their own Back link does, on phones, tablets and TVs alike. Only on the screen they opened on does it fall through to what follows. A ConsentIQ server that predates this step keeps the behavior below for every screen.
- System back is ignored on a first prompt on a phone or tablet, and closes re-opened screens. On a TV (television mode: Android TV, Google TV, Fire TV) the remote's Back also closes a first prompt, as TV apps are expected to let Back leave any screen: nothing is recorded, no TC string or other decision key is written, `onClose` fires, and the screens are shown again on the next launch. If the visitor had tapped the screens, or pressed select on a TV remote, D-pad or keyboard, the SDK hides them and waits up to 10 seconds for a choice already on its way before giving up.
- An open requested while the screens are already running is kept and runs as soon as they finish.
- `resetConsent()`, and consent the server reports as expired, remove the decision's `IABTCF_*` keys (all but `IABTCF_CmpSdkID`, `IABTCF_CmpSdkVersion` and `IABTCF_gdprApplies`), so the next start asks again. If TCF is turned off for the property, the next start removes every `IABTCF_*` key the SDK wrote. Keys written by another CMP are never touched.
- Vendor privacy links open in the system browser.
- If the screens cannot run on the device (no WebView, or a WebView without the web message listener feature), no `IABTCF_*` key is written, `onError` fires and the category sheet takes over for the session.
- A load failure or timeout fires `onError` and shows the category sheet; the next `showSheet()` tries the TCF screens again. A choice made on the category sheet meanwhile removes the old decision's `IABTCF_*` keys.

Give your settings screen a "Privacy choices" entry that calls `ConsentIQ.showSheet()`; it opens whichever of the two applies.

## Sheet behavior

- Title, button labels and category copy come from the property configuration in the visitor's language, so wording changes in the dashboard reach the app without an SDK update.
- Each category carries the organization's Essential or Non-essential label, the same ones its consent pages show; a cleared label shows no tag.
- The primary button is tinted with the banner's brand color, falling back to `#f97316`.
- The sheet takes the banner's background and text colors from the dashboard when the server sends them, with secondary text and dividers matched to a light or dark background. Without them, it follows your app's Material theme.
- Right-to-left languages (Arabic, Urdu, Kashmiri, Sindhi) lay the sheet out right-to-left.
- The "view notice" link opens the cookie notice in the system browser with the current language appended as `lang`.
- The back button and a swipe down call `dismissSheet()`.

## Limitations

- Play Integrity. Each submit carries a Play Integrity token from a classic request, whose nonce is the SHA-256 of the exact request body, so ConsentIQ can tell your app, installed from Google Play on a genuine device, from a script. To turn the check on, in Play Console (App integrity) choose to manage and download your own response encryption keys for classic requests, then enter the decryption and verification keys with your package name and signing certificate digest in the property's settings. ConsentIQ verifies tokens with those keys and never calls Google. Classic requests have a daily quota (10,000 a day by default; you can ask Google for more in Play Console). On devices without Google Play services, once the quota is spent, or when the check fails, nothing is sent and ConsentIQ asks for the captcha below instead.
- Captcha. When "Require CAPTCHA" is on for the property, the SDK runs Cloudflare Turnstile in a web view, loaded from `consent.iqworks.ai` (your `apiUrl`) and `challenges.cloudflare.com`, before each submit. The exception is a property whose config says `captchaProofAccepted` (ConsentIQ can verify your app's Play Integrity proof in place of the captcha): there a submit with a proof is sent first without one, and only if ConsentIQ refuses it for want of a captcha (`400 CAPTCHA_FAILED` or `428`) does the SDK solve one and send it once more. ConsentIQ may also ask for a captcha on any property when a submit looks automated; the SDK then solves one and submits once more. The check runs invisibly; if it has not finished within a few seconds it is shown in a dialog with a Cancel button, so a visitor Cloudflare wants to click can do so. If the check fails, times out or is cancelled, nothing more is sent, the decision is handled as a failed submit (above), and the SDK logs `[ConsentIQ] Captcha check failed; consent not submitted`. `FormConsent` uses the web view that `ConsentIQ.init` sets up, so call `init` first. List Cloudflare Turnstile in your app's privacy disclosures.
- Regulation detection uses the server's view of the device's IP address. There is no client-side override.
- The SDK does not block third-party SDKs on its own. Read `hasConsent` before starting them.

## License

MIT. See [LICENSE](LICENSE).
