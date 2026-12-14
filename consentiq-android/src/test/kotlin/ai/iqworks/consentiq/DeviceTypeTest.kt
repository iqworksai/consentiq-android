package ai.iqworks.consentiq

import android.content.res.Configuration
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class DeviceTypeTest {
    @Test
    fun televisionModeIsATvWhateverItsWidth() {
        assertEquals("tv", deviceTypeFor(Configuration.UI_MODE_TYPE_TELEVISION, 540))
        assertEquals("tv", deviceTypeFor(Configuration.UI_MODE_TYPE_TELEVISION, 960))
    }

    @Test
    fun otherwiseSmallestWidthSplitsTabletFromMobileAt600dp() {
        assertEquals("tablet", deviceTypeFor(Configuration.UI_MODE_TYPE_NORMAL, 600))
        assertEquals("tablet", deviceTypeFor(Configuration.UI_MODE_TYPE_NORMAL, 800))
        assertEquals("mobile", deviceTypeFor(Configuration.UI_MODE_TYPE_NORMAL, 599))
        assertEquals("mobile", deviceTypeFor(Configuration.UI_MODE_TYPE_UNDEFINED, Configuration.SMALLEST_SCREEN_WIDTH_DP_UNDEFINED))
    }

    @Test
    fun aSubmissionCarriesItsContextOnlyWhenItHasADeviceType() {
        val bare = ConsentSubmission(subjectId = "s").toJson("pk")
        assertFalse(bare.has("context"))
        assertFalse(ConsentSubmission(subjectId = "s", context = ConsentContext()).toJson("pk").has("context"))
        val tv = ConsentSubmission(subjectId = "s", context = ConsentContext(DEVICE_TYPE_TV)).toJson("pk")
        assertEquals("""{"deviceType":"tv"}""", tv.getJSONObject("context").toString())
    }

    @Test
    fun theClientFillsInItsDeviceTypeAndAnExplicitContextWins() =
        runTest {
            val http = FakeHttpExecutor()
            http.on("POST", "/api/public/consent", body = Fixtures.SUBMIT_OK)
            val api = ConsentIQApiClient(Fixtures.PROPERTY_KEY, "http://stub", http, StandardTestDispatcher(testScheduler))

            api.submitConsent(ConsentSubmission(subjectId = "s"))
            api.deviceType = DEVICE_TYPE_TV
            api.submitConsent(ConsentSubmission(subjectId = "s"))
            api.submitConsent(ConsentSubmission(subjectId = "s", context = ConsentContext(DEVICE_TYPE_TABLET)))
            api.submitConsent(ConsentSubmission(subjectId = "s", context = ConsentContext()))

            val posts = http.posts()
            assertFalse(posts[0].has("context"))
            assertEquals("tv", posts[1].getJSONObject("context").getString("deviceType"))
            assertEquals("tablet", posts[2].getJSONObject("context").getString("deviceType"))
            assertEquals("tv", posts[3].getJSONObject("context").getString("deviceType"))
        }

    @Test
    fun theTcfPageIsToldTheDeviceTypeOnlyWhenKnown() {
        val tv =
            JSONObject(
                tcfStartScript(
                    "s",
                    null,
                    null,
                    false,
                    "run-1",
                    deviceType = DEVICE_TYPE_TV,
                ).removePrefix("window.consentiqTcfStart(").removeSuffix(")"),
            )
        assertEquals("tv", tv.getString("deviceType"))
        val none = JSONObject(tcfStartScript("s", null, null, false, "run-1").removePrefix("window.consentiqTcfStart(").removeSuffix(")"))
        assertFalse(none.has("deviceType"))
    }
}
