@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package com.nuvio.app.features.profiles

import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.Foundation.NSUserDefaults
import platform.LocalAuthentication.LAContext
import platform.LocalAuthentication.LAErrorAppCancel
import platform.LocalAuthentication.LAErrorBiometryLockout
import platform.LocalAuthentication.LAErrorBiometryNotAvailable
import platform.LocalAuthentication.LAErrorBiometryNotEnrolled
import platform.LocalAuthentication.LAErrorPasscodeNotSet
import platform.LocalAuthentication.LAErrorSystemCancel
import platform.LocalAuthentication.LAErrorUserCancel
import platform.LocalAuthentication.LAErrorUserFallback
import platform.LocalAuthentication.LAPolicyDeviceOwnerAuthenticationWithBiometrics

/**
 * iOS biometric profile unlock backed by LocalAuthentication (Face ID / Touch ID).
 */
actual object ProfileBiometricAuth {
    private const val KEY_PREFIX = "nuvio_profile_biometric_enabled:"

    actual fun initialize(host: Any) = Unit

    private fun key(profileIndex: Int, userId: String): String = "$KEY_PREFIX$profileIndex:$userId"

    actual fun isAvailable(): Boolean {
        val context = LAContext()
        return context.canEvaluatePolicy(LAPolicyDeviceOwnerAuthenticationWithBiometrics, null)
    }

    actual suspend fun isConfigured(profileIndex: Int, userId: String): Boolean {
        if (profileIndex != 1 || userId.isBlank()) return false
        return NSUserDefaults.standardUserDefaults.boolForKey(key(profileIndex, userId))
    }

    actual suspend fun enable(profileIndex: Int, userId: String): ProfileBiometricResult {
        if (profileIndex != 1 || userId.isBlank() || !isAvailable()) {
            return ProfileBiometricResult.Unavailable
        }
        val result = evaluate("Confirm biometric unlock for this profile")
        if (result == ProfileBiometricResult.Success) {
            NSUserDefaults.standardUserDefaults.setBool(true, forKey = key(profileIndex, userId))
        }
        return result
    }

    actual suspend fun authenticate(profileIndex: Int, userId: String): ProfileBiometricResult {
        if (profileIndex != 1 || userId.isBlank()) return ProfileBiometricResult.Unavailable
        if (!isConfigured(profileIndex, userId)) return ProfileBiometricResult.NotConfigured
        return evaluate("Unlock this profile")
    }

    actual fun disable(profileIndex: Int, userId: String): Boolean {
        if (profileIndex != 1) return true
        if (userId.isBlank()) return false
        val defaults = NSUserDefaults.standardUserDefaults
        defaults.removeObjectForKey(key(profileIndex, userId))
        return !defaults.boolForKey(key(profileIndex, userId))
    }

    private suspend fun evaluate(reason: String): ProfileBiometricResult = withContext(Dispatchers.Main) {
        val context = LAContext()
        if (!context.canEvaluatePolicy(LAPolicyDeviceOwnerAuthenticationWithBiometrics, null)) {
            return@withContext ProfileBiometricResult.Unavailable
        }
        suspendCancellableCoroutine { continuation ->
            context.evaluatePolicy(
                policy = LAPolicyDeviceOwnerAuthenticationWithBiometrics,
                localizedReason = reason,
            ) { success, error ->
                if (!continuation.isActive) return@evaluatePolicy
                val result = if (success) {
                    ProfileBiometricResult.Success
                } else {
                    mapError(error?.code)
                }
                continuation.resume(result)
            }
        }
    }

    private fun mapError(code: Long?): ProfileBiometricResult = when (code) {
        LAErrorUserCancel, LAErrorSystemCancel, LAErrorAppCancel -> ProfileBiometricResult.Cancelled
        LAErrorUserFallback -> ProfileBiometricResult.FallbackRequested
        LAErrorBiometryNotAvailable, LAErrorBiometryNotEnrolled, LAErrorPasscodeNotSet -> ProfileBiometricResult.Unavailable
        LAErrorBiometryLockout -> ProfileBiometricResult.Failed
        else -> ProfileBiometricResult.Failed
    }
}
