package ai.iqworks.consentiq.compose

import ai.iqworks.consentiq.ConsentPage
import ai.iqworks.consentiq.PageConsentException
import ai.iqworks.consentiq.PageConsentItem
import ai.iqworks.consentiq.PageIdentifierFieldMode
import ai.iqworks.consentiq.PageIdentifierType
import ai.iqworks.consentiq.RecordedPageConsent
import android.content.res.Configuration
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.Collator
import java.util.Locale

class PageConsentFormHelpersTest {
    private val required = PageConsentItem("req", "Onboarding", null, emptyList(), isRequired = true)
    private val optional = PageConsentItem("opt", "Marketing", null, listOf("Email"), isRequired = false)

    private fun page(
        requireNoticeView: Boolean = false,
        labels: Map<String, String> = emptyMap(),
    ) = ConsentPage(
        token = "t",
        language = "en",
        languages = emptyList(),
        isRtl = false,
        identifierType = PageIdentifierType.EMAIL,
        defaultCountry = null,
        companyName = null,
        logoUrl = null,
        brandColor = null,
        intro = null,
        subtitle = null,
        statement = null,
        items = listOf(required, optional),
        noticeUrl = "https://x.test/notice",
        requireNoticeView = requireNoticeView,
        recordRefusals = false,
        requireCaptcha = false,
        labels = labels,
        hostedPageUrl = "https://x.test/portal/consent/t?lang=en",
        hostedPageReasons = emptyList(),
    )

    @Test
    fun theServersLabelWinsAndABlankOneFallsBackToEnglish() {
        assertEquals("Akzeptieren", pageLabel(mapOf("accept" to "Akzeptieren"), "accept"))
        assertEquals("Accept", pageLabel(mapOf("accept" to " "), "accept"))
        assertEquals("Accept", pageLabel(emptyMap(), "accept"))
        assertEquals("", pageLabel(emptyMap(), "unknownKey"))
    }

    @Test
    fun eachErrorShowsItsLabel() {
        val labels = mapOf("errInvalidEmail" to "bad email", "errInvalidPhone" to "bad phone", "errCaptcha" to "captcha")

        assertEquals("bad email", pageErrorMessage(PageConsentException.INVALID_IDENTIFIER, labels, isPhone = false))
        assertEquals("bad phone", pageErrorMessage(PageConsentException.INVALID_IDENTIFIER, labels, isPhone = true))
        assertEquals("captcha", pageErrorMessage(PageConsentException.CAPTCHA_FAILED, labels, isPhone = false))
        assertEquals("Network error. Please try again.", pageErrorMessage(PageConsentException.NETWORK, labels, isPhone = false))
        assertEquals("Open the privacy notice to continue.", pageErrorMessage(PageConsentException.NOTICE_NOT_OPENED, labels, false))
        for (code in listOf(PageConsentException.SERVER, PageConsentException.REFUSED, PageConsentException.DELIVERY_DISABLED)) {
            assertEquals("Could not record your consent. Please try again.", pageErrorMessage(code, labels, isPhone = false))
        }
    }

    @Test
    fun submitWaitsForTheNoticeOnlyWhereThePageRequiresIt() {
        assertTrue(canSubmitPage(page(), noticeOpened = false, submitting = false))
        assertFalse(canSubmitPage(page(requireNoticeView = true), noticeOpened = false, submitting = false))
        assertTrue(canSubmitPage(page(requireNoticeView = true), noticeOpened = true, submitting = false))
        assertFalse(canSubmitPage(page(), noticeOpened = true, submitting = true))
    }

    @Test
    fun nothingIsPreGrantedAndEveryItemFollowsItsSwitch() {
        assertEquals(mapOf("req" to false, "opt" to false), pageChoices(page(), emptyMap()))
        assertEquals(mapOf("req" to false, "opt" to true), pageChoices(page(), mapOf("req" to false, "opt" to true, "gone" to true)))
        assertEquals(mapOf("req" to true, "opt" to false), pageChoices(page(), mapOf("req" to true)))
    }

    @Test
    fun aRequiredItemLeftOffShowsTheTickRequiredLabel() {
        assertEquals("tick", pageErrorMessage(PageConsentException.REQUIRED_CONSENT_MISSING, mapOf("errTickRequired" to "tick"), false))
    }

    @Test
    fun requiredItemsCarryTheServersTag() {
        assertEquals("Required", itemTag(required, emptyMap()))
        assertEquals("*", itemTag(required, mapOf("required" to "*", "optional" to "")))
        assertNull(itemTag(required, mapOf("required" to "")))
        assertNull(itemTag(optional, mapOf("optional" to "")))
        assertEquals("Optional", itemTag(optional, mapOf("optional" to "Optional")))
    }

    @Test
    fun buttonTextContrastsWithTheBrandColor() {
        assertEquals(Color.White, contentColorOn(PAGE_DEFAULT_BRAND))
        assertEquals(Color(0xFF111827), contentColorOn(Color(0xFFFDE68A)))
    }

    @Test
    fun aLinkNothingCanOpenIsReportedAsBrowserUnavailable() {
        val errors = mutableListOf<PageConsentException>()

        val opened = openLink(television = false) { true }
        reportLink(opened, { errors += it })
        assertEquals(LinkOutcome.OPENED, opened)
        assertTrue(errors.isEmpty())

        val unavailable = openLink(television = false) { false }
        reportLink(unavailable, { errors += it })
        assertEquals(LinkOutcome.UNAVAILABLE, unavailable)
        assertEquals(PageConsentException.BROWSER_UNAVAILABLE, errors.single().code)
    }

    @Test
    fun aTvNeverOpensALinkAndDoesNotReportIt() {
        var tried = false
        val errors = mutableListOf<PageConsentException>()

        val outcome = openLink(television = true) { true.also { tried = true } }
        reportLink(outcome, { errors += it })

        assertEquals(LinkOutcome.SHOWN, outcome)
        assertFalse(tried)
        assertTrue(errors.isEmpty())
        assertNull(noticeOpenedAfter(outcome == LinkOutcome.OPENED, previous = null, now = 5))
    }

    @Test
    fun televisionModeIsReadFromTheUiMode() {
        assertTrue(isTelevisionUiMode(Configuration.UI_MODE_TYPE_TELEVISION or Configuration.UI_MODE_NIGHT_YES))
        assertFalse(isTelevisionUiMode(Configuration.UI_MODE_TYPE_NORMAL or Configuration.UI_MODE_NIGHT_NO))
    }

    @Test
    fun aPassedIdentifierIsLockedOrHiddenOnlyAsThePageSays() {
        assertEquals(PageIdentifierFieldMode.READONLY, identifierFieldShown(PageIdentifierFieldMode.READONLY, "a@example.com"))
        assertEquals(PageIdentifierFieldMode.HIDDEN, identifierFieldShown(PageIdentifierFieldMode.HIDDEN, "a@example.com"))
        assertEquals(PageIdentifierFieldMode.EDITABLE, identifierFieldShown(PageIdentifierFieldMode.HIDDEN, null))
        assertEquals(PageIdentifierFieldMode.EDITABLE, identifierFieldShown(PageIdentifierFieldMode.READONLY, " "))
    }

    @Test
    fun thePhoneCountryStartsAtTheDefaultAndIsSentOnlyWhereItWasShown() {
        val phone = page().copy(identifierType = PageIdentifierType.PHONE, defaultCountry = "in")

        assertEquals("IN", initialPhoneCountry("in"))
        assertNull(initialPhoneCountry("XX"))
        assertNull(initialPhoneCountry(null))
        assertEquals("IN", sentPhoneCountry(phone, identifier = null, chosen = null))
        assertEquals("AE", sentPhoneCountry(phone, identifier = null, chosen = "AE"))
        assertNull(sentPhoneCountry(phone.copy(identifierFieldMode = PageIdentifierFieldMode.HIDDEN), "98765 43210", "AE"))
        assertNull(sentPhoneCountry(page(), identifier = null, chosen = "AE"))
    }

    @Test
    fun countriesAreListedByNameInThePagesLanguage() {
        val countries = phoneCountries(Locale.ENGLISH)

        assertTrue(countries.size > 200)
        assertEquals("India", countries.single { it.first == "IN" }.second)
        assertEquals(countries.map { it.second }.sortedWith(Collator.getInstance(Locale.ENGLISH)), countries.map { it.second })
        assertEquals("Allemagne", phoneCountries(Locale.FRENCH).single { it.first == "DE" }.second)
    }

    @Test
    fun theNoticeCountsAsOpenedOnlyOnceItOpenedAndEachOpenRestartsItsTime() {
        assertNull(noticeOpenedAfter(opened = false, previous = null, now = 5))
        assertEquals(5L, noticeOpenedAfter(opened = true, previous = null, now = 5))
        assertEquals(5L, noticeOpenedAfter(opened = true, previous = 3, now = 5))
        assertEquals(3L, noticeOpenedAfter(opened = false, previous = 3, now = 5))
    }

    @Test
    fun choicesAndARecordedConsentSurviveSaving() {
        val choices = mapOf("11111111-1111-4111-8111-111111111111" to true, "22222222-2222-4222-8222-222222222222" to false)
        assertEquals(choices, decodeChoices(encodeChoices(choices)))
        assertEquals(emptyMap<String, Boolean>(), decodeChoices(encodeChoices(emptyMap())))

        val recorded = RecordedPageConsent("pc-1", "hash-1", choices, isRefusal = false)
        assertEquals(recorded, decodeRecorded(encodeRecorded(recorded)))
        val refusal = RecordedPageConsent("pc-2", "", emptyMap(), isRefusal = true)
        assertEquals(refusal, decodeRecorded(encodeRecorded(refusal)))
        assertNull(decodeRecorded(listOf("pc-1")))
    }

    @Test
    fun savedStateBelongsToOnePersonAndItsKeyIsTheSameInANewProcess() {
        val alice = PagePerson("t", "https://x.test", "alice@example.com", "v2.1.sig")

        assertEquals(alice, alice.copy())
        assertEquals(alice.hashCode(), PagePerson("t", "https://x.test", "alice@example.com", "v2.1.sig").hashCode())
        assertNotEquals(alice.hashCode(), alice.copy(identifier = "bob@example.com").hashCode())
        assertNotEquals(alice, alice.copy(identityToken = null))
        assertNotEquals(alice, alice.copy(apiUrl = "https://y.test"))
        assertNotEquals(alice, alice.copy(token = "u"))
        // Built from String hashes alone, which the JVM defines, so the saved entries are found again after process death.
        val expected =
            (("t".hashCode() * 31 + "https://x.test".hashCode()) * 31 + "alice@example.com".hashCode()) * 31 + "v2.1.sig".hashCode()
        assertEquals(expected, alice.hashCode())
        assertEquals(("t".hashCode() * 31 + "u".hashCode()) * 31 * 31, PagePerson("t", "u", null, null).hashCode())
    }
}
