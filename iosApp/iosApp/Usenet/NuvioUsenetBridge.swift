import Darwin
import Foundation
import ComposeApp

/// Called from `iOSApp.init()`: registers the in-process Usenet engine bridge with Kotlin
/// (same startup pattern as `NuvioGoogleCastRegistration`).
enum NuvioUsenetRegistration {
    static func register() {
        NuvioUsenetBridgeImpl.shared.registerWithKotlin()
    }
}

/// Swift side of the iOS Usenet engine, linked from `NuvioUsenet.xcframework`
/// (`cmd/nuvio-usenet-ios` in the engine repository). Kotlin's `IosUsenetEngineHost` builds the
/// bootstrap record and calls `start` / `stop` on IO workers; the engine serves its loopback HTTP
/// API inside this process, just as the Android sidecar process does.
///
/// The exported C functions (`nuvio_usenet_start`, `nuvio_usenet_stop`, `nuvio_usenet_free`) are
/// visible through the bridging header `Usenet/NuvioUsenetBridge.h`. `start` and `stop` block the
/// calling thread, so never call them on the main thread.
final class NuvioUsenetBridgeImpl: NSObject, NuvioUsenetEngineBridge {
    static let shared = NuvioUsenetBridgeImpl()

    private let lock = NSLock()
    private var registered = false

    private override init() {
        super.init()
    }

    func registerWithKotlin() {
        guard !registered else { return }
        registered = true
        NuvioUsenetEngineBridgeRegistry.shared.registerBridge(bridge: self)
    }

    // MARK: - NuvioUsenetEngineBridge

    func isAvailable() -> Bool {
        return true
    }

    func start(bootstrapJson: String) -> String {
        lock.lock()
        defer { lock.unlock() }
        guard let input = strdup(bootstrapJson) else {
            return "{\"error\":\"Could not encode the engine bootstrap\"}"
        }
        defer { free(input) }
        guard let raw = nuvio_usenet_start(input) else {
            return "{\"error\":\"The Usenet engine did not answer\"}"
        }
        let record = String(cString: raw)
        nuvio_usenet_free(raw)
        return record
    }

    func stop() {
        lock.lock()
        defer { lock.unlock() }
        nuvio_usenet_stop()
    }
}
