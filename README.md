# ConsentIQ Android SDK

The Android SDK for [ConsentIQ](https://consent.iqworks.ai), the IQWorks consent management platform. It fetches your property's configuration, shows a consent sheet on first launch, records the visitor's choices against a pseudonymous subject id, and lets your app gate features on consent.

Two artifacts are published to Maven Central:

- `ai.iqworks:consentiq-android`: the client, models, storage and state machine. Depends on `kotlinx-coroutines-android` and `androidx.webkit`.
- `ai.iqworks:consentiq-android-compose`: a Jetpack Compose `ConsentSheet` and `ConsentGate` on top of the core. Pulls the core in transitively.

Requirements: minSdk 24, Kotlin 2.x, Jetpack Compose with Material 3 for the Compose module.

Runs on phones, tablets, Android TV, Google TV and Fire TV. The TCF screens work with a TV remote: its Back button steps back a screen, and closes them from the first (with a current ConsentIQ server; an older one closes them from any screen).

## Install

With Compose (recommended):

```kotlin
dependencies {
    implementation("ai.iqworks:consentiq-android-compose:1.2.0")
}
```

Core only, if you render your own consent UI:

```kotlin
dependencies {
    implementation("ai.iqworks:consentiq-android:1.2.0")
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
