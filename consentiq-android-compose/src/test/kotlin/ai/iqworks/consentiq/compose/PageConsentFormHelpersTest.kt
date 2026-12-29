package ai.iqworks.consentiq.compose

import ai.iqworks.consentiq.ConsentPage
import ai.iqworks.consentiq.PageConsentException
import ai.iqworks.consentiq.PageConsentItem
import ai.iqworks.consentiq.PageIdentifierType
import ai.iqworks.consentiq.RecordedPageConsent
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun requiredItemsAreAlwaysOnAndOthersFollowTheSwitches() {
        assertEquals(mapOf("req" to true, "opt" to false), pageChoices(page(), emptyMap()))
        assertEquals(mapOf("req" to true, "opt" to true), pageChoices(page(), mapOf("req" to false, "opt" to true, "gone" to true)))
    }

    @Test
    fun requiredItemsCarryTheServersTag() {
        assertEquals("Required", itemTag(required, emptyMap()))
        assertEquals("*", itemTag(required, mapOf("required" to "*", "optional" to "")))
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
        val opened = mutableListOf<String>()

        assertTrue(openOrReport("https://x.test/notice", { opened.add(it) }, { errors += it }))
        assertTrue(errors.isEmpty())

        assertFalse(openOrReport("https://x.test/portal", { false }, { errors += it }))
        assertEquals(listOf("https://x.test/notice"), opened)
        assertEquals(PageConsentException.BROWSER_UNAVAILABLE, errors.single().code)
    }

    @Test
    fun theNoticeCountsAsOpenedOnlyOnceItOpenedAndKeepsItsFirstTime() {
        assertNull(noticeOpenedAfter(opened = false, previous = null, now = 5))
        assertEquals(5L, noticeOpenedAfter(opened = true, previous = null, now = 5))
        assertEquals(3L, noticeOpenedAfter(opened = true, previous = 3, now = 5))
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
}
