package com.nuvio.app.features.profiles

// Stub for the sideload test build: biometric profile unlock is not wired on iOS yet.
actual object ProfileBiometricAuth {
    actual fun initialize(host: Any) = Unit

    actual fun isAvailable(): Boolean = false

    actual suspend fun isConfigured(profileIndex: Int, userId: String): Boolean = false

    actual suspend fun enable(profileIndex: Int, userId: String): ProfileBiometricResult =
        ProfileBiometricResult.Unavailable

    actual suspend fun authenticate(profileIndex: Int, userId: String): ProfileBiometricResult =
        ProfileBiometricResult.Unavailable

    actual fun disable(profileIndex: Int, userId: String): Boolean = false
}
