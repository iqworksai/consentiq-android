package ai.iqworks.consentiq

import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TcfRemoteKeyTest {
    @Test
    fun aReleasedSelectKeyCountsAsInteraction() {
        listOf(
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_SPACE,
            KeyEvent.KEYCODE_BUTTON_A,
        ).forEach { assertTrue("keyCode $it", isSelectKeyUp(KeyEvent.ACTION_UP, it)) }
    }

    @Test
    fun aPressedSelectKeyDoesNotCountUntilReleased() {
        assertFalse(isSelectKeyUp(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER))
    }

    @Test
    fun movingFocusOrGoingBackIsNotInteraction() {
        listOf(
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_TAB,
        ).forEach { assertFalse("keyCode $it", isSelectKeyUp(KeyEvent.ACTION_UP, it)) }
    }
}
