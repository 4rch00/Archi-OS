package com.nuvio.app.youtube

import com.liskovsoft.googlecommon.common.locale.LocaleManager

internal actual fun applyYouTubeContentRegion(region: String) {
    LocaleManager.setCountryOverride(region.takeIf { it.isNotBlank() })
}
