package ai.iqworks.consentiq

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TcfPageBackTest {
    @Test
    fun backIsConsumedOnlyWhenThePageSteppedBackALayer() {
        assertTrue(pageSteppedBack("true"))
    }

    @Test
    fun theFirstLayerAnOlderPageOrAFailedEvaluationFallThroughToTheSdksBack() {
        listOf("false", "null", null, "", "\"true\"", "1", "undefined").forEach {
            assertFalse("result $it", pageSteppedBack(it))
        }
    }
}
