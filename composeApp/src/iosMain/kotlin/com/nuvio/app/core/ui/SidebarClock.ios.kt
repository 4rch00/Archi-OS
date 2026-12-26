package com.nuvio.app.core.ui

import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter

internal actual fun formatNow(pattern: String): String =
    NSDateFormatter().apply { dateFormat = pattern }.stringFromDate(NSDate())
