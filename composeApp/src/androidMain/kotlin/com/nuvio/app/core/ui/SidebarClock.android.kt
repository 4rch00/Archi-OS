package com.nuvio.app.core.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal actual fun formatNow(pattern: String): String = SimpleDateFormat(pattern, Locale.getDefault()).format(Date())
