package com.nuvio.app.features.updater

enum class UpdateChannel(val storedValue: String) {
    STABLE("stable"),
    BETA("beta");

    companion object {
        fun fromStoredValue(value: String?): UpdateChannel? = entries.firstOrNull {
            it.storedValue.equals(value, ignoreCase = true)
        }

        /** Archi OS only has betas so far, so everyone gets every release unless they choose Stable. */
        @Suppress("UNUSED_PARAMETER")
        fun defaultForVersion(versionName: String): UpdateChannel = BETA
    }
}
