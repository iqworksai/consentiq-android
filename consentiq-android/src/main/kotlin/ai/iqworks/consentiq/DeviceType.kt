package ai.iqworks.consentiq

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration

public const val DEVICE_TYPE_MOBILE: String = "mobile"
public const val DEVICE_TYPE_TABLET: String = "tablet"
public const val DEVICE_TYPE_TV: String = "tv"

// Android TV, Google TV and Fire TV all report the television UI mode. Otherwise Android's own tablet
// line: a smallest width of 600dp or more.
internal fun deviceTypeFor(
    uiModeType: Int,
    smallestScreenWidthDp: Int,
): String =
    when {
        uiModeType == Configuration.UI_MODE_TYPE_TELEVISION -> DEVICE_TYPE_TV
        smallestScreenWidthDp >= TABLET_MIN_WIDTH_DP -> DEVICE_TYPE_TABLET
        else -> DEVICE_TYPE_MOBILE
    }

internal fun deviceTypeOf(context: Context): String {
    val uiMode =
        (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType ?: Configuration.UI_MODE_TYPE_UNDEFINED
    val smallestWidth = context.resources?.configuration?.smallestScreenWidthDp ?: Configuration.SMALLEST_SCREEN_WIDTH_DP_UNDEFINED
    return deviceTypeFor(uiMode, smallestWidth)
}

private const val TABLET_MIN_WIDTH_DP = 600
