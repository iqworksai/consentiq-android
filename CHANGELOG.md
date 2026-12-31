# Changelog

## Unreleased

- Cookie preferences show the organization's Essential and Non-essential labels beside each category, in the visitor's language. A cleared label shows no tag, and a server that does not send them leaves the sheet as before. New `TranslationSet.essentialLabel` and `TranslationSet.nonEssentialLabel`.
- `PageConsentForm` shows no tag on a required item when the organization cleared its Essential label. It showed "Required".
- `PageConsentForm` keeps an item's Essential or Non-essential label visible beside a long item name. The name took the whole line and hid it.

## 1.3.0

1.2.0 was never published. 1.3.0 is the first release after 1.0.0 and also carries its changes.

- Page consent: a named person (email or phone) agreeing to a consent page's items under its privacy notice, recorded through `GET /api/public/consent-point/{token}` and `POST /api/public/collect` as an app caller (`mode: "api"`). New in the core: `PageConsent(token, apiUrl, identityToken, debug)` with `load(language)`, `submit(page, identifier, consents, noticeOpenedAtMillis)` and `refuse(page, identifier)`, the `ConsentPage`, `PageConsentItem`, `PageLanguage`, `PageIdentifierType` and `RecordedPageConsent` models, and `PageConsentException` with a stable `code` (`not_found`, `invalid_identifier`, `required_consent_missing`, `notice_not_opened`, `hosted_page_required`, `browser_unavailable`, `captcha_failed`, `delivery_disabled`, `refusals_not_recorded`, `identity_not_verified`, `rate_limited`, `refused`, `server`, `network`). Java callers get `loadAsync`, `submitAsync` and `refuseAsync` with a `PageConsentCallback` answered on the main thread.
- New in the Compose module: `PageConsentForm`, a ready-made form in the page's language, direction and brand color, and `PageConsentFormView`, the same form as a View for Java and XML layouts.
- A page this version does not draw (a child page, a notice that asks who the consent is for, or a required extra field) reports `requiresHostedPage` with its `hostedPageReasons` (`child_page`, `guardian_gate`, `required_fields`) and `hostedPageUrl`. The form opens it in the system browser or hands it to `onHostedPage`; `submit` and `refuse` fail with `hosted_page_required`.
- With "require the privacy notice to be opened" on, `submit` needs `noticeOpenedAtMillis`, at most a day old and not more than a minute ahead, and the form keeps Accept off until the notice was opened, since ConsentIQ checks this only on its own hosted page and drops an older time. Each open takes the time afresh, and Accept forgets a time past a day. New `PageConsent.isNoticeOpenTimeValid`.
- Page consent solves a captcha before the first post when the page requires one and no `identityToken` is passed, and otherwise only when a post sent without one is answered `428` or `400 CAPTCHA_FAILED`, retrying the same decision (same nonce) once. The captcha page is loaded with the consent page token. Each post carries the Play Integrity proof over its exact body and the device type, as cookie consent does.
- `ConsentIQConfig.builder(propertyKey)` (and `ConsentIQConfig.Builder`) builds the cookie consent config from Java, with `Runnable`, `Consumer` and `BiConsumer` listeners.
- `load` asks for a language by its base code, the one the app names or else the device's (where the page follows the device), and loads the page's default language when the page does not offer it.
- The form counts the privacy notice as opened only once the system opened the link. Where no browser can open the notice or the hosted page (a TV or Fire TV without one), the form shows the link as selectable text and reports the new code `browser_unavailable` to `onError`.
- The form keeps its choices, the notice open time and a recorded consent across rotation and activity recreation, opens the hosted page by itself only once per token, and never returns to the form after recording. A submit runs in a ViewModel, so a rotation during it cannot leave the form open for a second consent. A form closed and opened again starts fresh, and a submit still in flight when its form closed never reaches the next one. The Compose module now depends on `androidx.lifecycle:lifecycle-viewmodel-compose`.
- The form pre-grants nothing, required items included: every item starts off, and Accept with a required item off shows `errTickRequired` and sends nothing. The switches are locked while a submit is in flight.
- A phone page has a country picker, starting at the page's `defaultCountry`; the chosen country is sent as `phoneCountry` only for a number without `+`. `submit`, `refuse`, `submitAsync` and `refuseAsync` take an optional `phoneCountry`, defaulting to the page's `defaultCountry`.
- The page's identifier field mode is honored for an identifier the app passes: read-only locks the field, hidden leaves it out. New `ConsentPage.identifierFieldMode` (`PageIdentifierFieldMode`).
- A different token, API URL, identifier or identity token starts the form over, so one person never sees another's choices or thank-you text. This holds when the activity is recreated for another person too: the form's saved state is kept per person.
- On a TV (television mode) the form never opens a link, as Android TV's browser stub accepts every link and opens nothing. It shows the notice or hosted page link as text, never counts the notice as opened, and on a page that requires the notice also shows the hosted page's link to consent on a phone.

## 1.2.0

1.0.1 and 1.1.0 were never published. 1.2.0 is the first release after 1.0.0 and also carries their changes.

- Attest first. On a property with "Require CAPTCHA" on whose config says `captchaProofAccepted: true` (ConsentIQ can verify this app's proof in place of the captcha), a submit that carries a Play Integrity proof is sent without a captcha. Only if ConsentIQ refuses it for want of one (`400 CAPTCHA_FAILED` or `428 CAPTCHA_REQUIRED`) does the SDK solve one challenge and send it once more, with a fresh Play Integrity token. Where the config does not say so (a server that predates the field, or a property without the Play Integrity response keys), or no proof can be had (no Play services, the quota spent), the captcha is solved before the first submit, as before. `FormConsent.submit()` follows the same rule. New optional `PropertyConfig.captchaProofAccepted`, `false` when absent.
- Each submit reports the device it was made on as `context.deviceType`: `tv` when the system is in television mode (Android TV, Google TV, Fire TV), else `tablet` for a smallest screen width of 600dp or more, else `mobile`. The in-app TCF page is given the same value and sends it with the consent it records, so that ConsentIQ can tell TV consents apart. The type is detected once at `ConsentIQ.init`. New optional `ConsentSubmission.context` (`ConsentContext`) and the `DEVICE_TYPE_MOBILE`, `DEVICE_TYPE_TABLET` and `DEVICE_TYPE_TV` constants; a submission that names its own `deviceType` keeps it.
- `ConsentIQException` has a new `errorCode`, the server's stable error code (for example `CAPTCHA_FAILED`), or `null` when the answer carried none.
- Public constructors and functions changed since 1.0.0, each new parameter with a default: `ConsentSubmission` (`captchaToken`, `identityToken`, `subjectSource`, `noticeVersion`, `context`), `PropertyConfig` (`tcf`, `captchaProofAccepted`), `BannerConfig` (`bannerBgColor`, `bannerTextColor`, `noticeVersion`), `ConsentIQConfig` (`identityToken` and `playIntegrityCloudProjectNumber` inserted after `debug`, and `onError` added last), the public `FormConsent` constructor (`identityToken` inserted before `api`, and `identityFor` added last), and `ConsentIQApiClient.getConsent` (`identityToken`). Kotlin source that names its arguments keeps compiling; source that passes `ConsentIQConfig` or `FormConsent` arguments by position past the inserted ones does not. Every JVM signature above changed, so code compiled against 1.0.0 must be rebuilt.
- `ConsentIQConfig`'s last parameter is now `onError`, so a trailing lambda written for `onClose`, such as `ConsentIQConfig(propertyKey = "k") { ... }`, now binds to `onError`. Name `onClose` explicitly: `ConsentIQConfig(propertyKey = "k", onClose = { ... })`.
- `ConsentIQApiClient.getConsent` sends the subject id as one encoded path segment, so an id containing `/`, `?`, `#`, spaces or other reserved characters is looked up as itself. 1.0.0 put the id into the URL as written.
- Android TV, Google TV and Fire TV are supported. The TCF screens work with a TV remote: pressing select (D-pad center, Enter, Space or a gamepad A button) counts as interaction, so system back on re-opened screens waits for a choice already on its way, as it does after a tap. On a TV, the remote's Back also closes a first prompt, which phones and tablets still ignore (after the same wait of up to 10 seconds for a choice already on its way, if the visitor had pressed select): it records nothing, writes no TC string or other decision key, fires `onClose`, and the screens are shown again on the next launch. The example app declares `LEANBACK_LAUNCHER`, a TV banner, and leanback and touchscreen as optional features, so it installs on TV devices.
- System back steps back one screen inside the TCF screens (from the details back to the first screen, for example), as the screens' own Back link does, on phones, tablets and TVs. Only on the screen they opened on does Back close them or, on a phone's first prompt, do nothing, as before. Against a ConsentIQ server that predates this, Back behaves as before on every screen.
- A TCF decision writes Google's Additional Consent string, `IABTCF_AddtlConsent`, to the default `SharedPreferences` when the consent page sends it. A later decision without it removes the stored value, and `resetConsent()`, expired consent and turning TCF off remove it with the other TCF decision keys.
- A property config that cannot be fetched (offline, DNS, a server error) fires `onError` with code `config_load_failed` and the reason in `message`. It was only logged before.
- A decision ConsentIQ has not recorded is kept for a later resend on no answer, a `5xx`, `429` or an unanswered challenge, not only on `429`, and a newer decision replaces it. A `400`, `403`, `404`, `409` or `422`, or any failure on a property that requires a captcha on every submit, drops it with its local cache, fires `onError` (`consent_refused`), and the next launch asks again with nothing granted. A kept decision carries the notice version it was made under and is dropped when the notice or the categories change.
- The local cache is written before the post and belongs to its subject id; a different subject id shows the sheet again.
- `identityToken` is sent only with a subject id you supply. `FormConsent` takes `identityFor` and sends the signed identifier when the subject is that identifier written differently.
- A restore refused with `403` drops the local cache, fires `onError` and shows the sheet.
- A supplied subject id containing `:` is refused: `ConsentIQ.init` fires `onError` with `invalid_subject_id` and keeps consent on the device only, and `FormConsent.submit()` returns `null` for such an id.
- The in-app TCF page receives the `identityToken` for a subject id you supply.
- A TCF decision the in-app page could not record with ConsentIQ (`recorded: false`) applies for the session, but is not kept: the local cache and the stored TC string are dropped, the next launch asks again with nothing granted, and `onError` fires with `consent_refused` and the record's HTTP status.

- When ConsentIQ answers a submit with `428 captcha_required`, which it can do on any property when a submit looks automated, the SDK solves one Cloudflare Turnstile challenge and submits once more. `FormConsent.submit()` does the same.
- The captcha page is loaded with the property key, so a token is accepted only for that property.
- A challenge stays hidden unless Cloudflare asks for interaction; then it is shown in a dialog with the system Cancel button. Once shown it waits up to 2 minutes. Cancelling, a failure or a timeout sends nothing more, keeps the local state and logs the usual captcha warning.
- Play Integrity: each submit sends `X-ConsentIQ-Integrity`, a Play Integrity token from a classic request whose nonce is the SHA-256 of the exact request body. ConsentIQ verifies it with the response keys you download from Play Console. Where the check cannot run (no Play services, the daily quota spent), nothing is sent and ConsentIQ asks for a captcha instead. The new `ConsentIQConfig.playIntegrityCloudProjectNumber` is only needed for an app also distributed outside Google Play. Adds `com.google.android.play:integrity`.
- A submit ConsentIQ answers with `429` is kept and sent once more on the next launch, without a captcha; it is dropped once recorded, after three attempts, or after seven days. A `400`, `404`, `409` or `422` answer drops it. A `403` (an identity token that did not verify, or one the property requires) fires `onError` with code `consent_refused` and is not retried. It is resent only for the same subject id, property and API URL; a newer decision replaces it; a newer record on ConsentIQ wins over it; and a `429` that arrives after `resetConsent()` is ignored.
- A subject id you supply (`ConsentIQConfig.subjectId`, `FormConsent`) is sent with `subjectSource: "site"` on every write, and to the in-app TCF page, so ConsentIQ stores it apart from the ids the SDK generates. Its stored consent is restored with `POST /api/public/consent/{key}/{subjectId}` and the `identityToken`, which reads only records ConsentIQ verified; without a token the SDK does not look it up and relies on the copy on the device. Generated ids are still restored with the open lookup.
- A Play Integrity call that is cancelled or takes longer than 10 seconds falls back to the captcha instead of holding the submission.
- `ConsentIQConfig.identityToken`, `FormConsent(identityToken = ...)` and `ConsentSubmission.identityToken` send your server's signature for the person with each submit, unread by the SDK.
- `ConsentSheet` uses the banner's `bannerBgColor` and `bannerTextColor` from the dashboard when present (new optional `BannerConfig` fields), and keeps the app's Material theme when they are absent. Invalid hex colors, including the brand color, are now ignored.
- IAB TCF in-app support. When the property has TCF on, the SDK writes the `IABTCF_*` keys to the app's default `SharedPreferences` and shows ConsentIQ's hosted TCF screens full-screen in a web view, in place of the category sheet, for visitors where GDPR applies. Where it does not apply, the SDK writes `IABTCF_gdprApplies = 0` and keeps the sheet.
- `ConsentIQ.showSheet()` re-opens the TCF screens when TCF is active. `ConsentIQ.showTcfPreferences()` does the same and returns `false` when TCF is not active.
- New `ConsentIQState.isTcfActive` and `ConsentIQ.isTcfActive`.
- New `onError(ErrorInfo)` callback on `ConsentIQConfig`. If the TCF screens cannot run, it fires and the SDK falls back to the category sheet; after a transient failure the next open tries the TCF screens again.
- `PropertyConfig` has a new optional `tcf` field (`TcfSettings`).
- `resetConsent()`, and consent the server reports as expired, also clear the stored TCF decision and remove its `IABTCF_*` keys, keeping `IABTCF_CmpSdkID`, `IABTCF_CmpSdkVersion` and `IABTCF_gdprApplies`. Keys are only removed while `IABTCF_CmpSdkID` is still the one this SDK wrote.
- If TCF is later turned off for the property, the next start removes every `IABTCF_*` key this SDK wrote, again only while `IABTCF_CmpSdkID` is still its own.

## 1.1.0

- Properties with "Require CAPTCHA" on now accept consent from the SDK. Before each submit, the SDK runs Cloudflare Turnstile invisibly in a hidden web view and sends the token with the consent. If the check fails or needs user interaction, nothing is sent, the local state is kept, and the SDK logs `[ConsentIQ] Captcha check failed; consent not submitted`.
- `FormConsent` runs the same check, using the web view that `ConsentIQ.init` sets up.
- `ConsentSubmission` has a new optional `captchaToken` field.
- The startup warning that mobile SDKs cannot satisfy a captcha is gone.
- The core now depends on `androidx.webkit` 1.17.1.

## 1.0.1

- Debug logs no longer include the subject id.
- The example app turns on debug logging in debuggable builds only.
- README: a caller-supplied `subjectId` must be random and unguessable.

## 1.0.0

Initial release.

- `ai.iqworks:consentiq-android`: `ConsentIQ` singleton with `StateFlow` state, `ConsentIQApiClient` for the public config, consent, submit and verify endpoints, `SharedPreferences` storage for the subject id and consent cache, `FormConsent` for marketing forms.
- `ai.iqworks:consentiq-android-compose`: `ConsentSheet` (Material 3 modal bottom sheet, server-provided labels, RTL layout, brand color) and `ConsentGate`.
- Example app under `example/`.
