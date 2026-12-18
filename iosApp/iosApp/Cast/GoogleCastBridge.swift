import Foundation
import UIKit
import GoogleCast
import ComposeApp

/// Called from `iOSApp.init()`: initializes the Cast SDK singleton and registers the Chromecast
/// bridge with Kotlin (same startup pattern as `NuvioPlayerRegistration`).
enum NuvioGoogleCastRegistration {
    static func register() {
        if Thread.isMainThread {
            GoogleCastBridgeImpl.shared.registerWithKotlin()
        } else {
            DispatchQueue.main.async {
                GoogleCastBridgeImpl.shared.registerWithKotlin()
            }
        }
    }
}

/// Swift side of the iOS Google Cast (Chromecast) integration.
///
/// Kotlin's `IosDlnaCast` owns the shared cast flow (link resolution, relay preparation and the
/// active target). This class implements the Kotlin `NuvioGoogleCastBridge` protocol so Kotlin can
/// open the native device picker and send load/playback/volume commands, and calls back into
/// Kotlin's `NuvioGoogleCastListener` with a JSON state snapshot so the shared Compose cast overlay
/// and controls work for Chromecast just like they do for DLNA TVs.
final class GoogleCastBridgeImpl: NSObject, NuvioGoogleCastBridge, GCKSessionManagerListener, GCKRemoteMediaClientListener, GCKRequestDelegate {
    static let shared = GoogleCastBridgeImpl()

    private static let discoveryStartedKey = "NuvioGoogleCastDiscoveryStarted"

    private struct PendingLoad {
        let url: String
        let contentType: String
        let title: String
        let subtitle: String?
        let poster: String?
        let positionMs: Int64
        let live: Bool
    }

    private let receiverApplicationID = kGCKDefaultMediaReceiverApplicationID

    private var listener: NuvioGoogleCastListener?
    private var configured = false
    private var registered = false

    private var activeClient: GCKRemoteMediaClient?
    private var activeDeviceName: String?
    private var pendingDevice: GCKDevice?
    private var pendingLoad: PendingLoad?
    private var loadRequest: GCKRequest?
    private var pendingMessage: String?
    private var lastLive = false
    private var lastPlaying = false
    private var lastEndedSessionID: String?
    private var progressTimer: Timer?

    private var pickerAlert: UIAlertController?
    private var pickerPollTimer: Timer?
    private var pickerGeneration = 0

    private override init() {
        super.init()
    }

    // MARK: - Setup

    func registerWithKotlin() {
        configureIfNeeded()
        guard !registered else { return }
        registered = true
        NuvioGoogleCastBridgeRegistry.shared.registerBridge(bridge: self)
    }

    private func configureIfNeeded() {
        guard !configured else { return }
        guard Thread.isMainThread else {
            DispatchQueue.main.async { [weak self] in self?.configureIfNeeded() }
            return
        }
        configured = true
        if !GCKCastContext.isSharedInstanceInitialized() {
            let criteria = GCKDiscoveryCriteria(applicationID: receiverApplicationID)
            let options = GCKCastOptions(discoveryCriteria: criteria)
            GCKCastContext.setSharedInstanceWith(options)
        }
        let context = GCKCastContext.sharedInstance()
        context.sessionManager.add(self)
        // Custom device picker: discovery is not started automatically (Cast SDK 4.5.0+). Start it
        // at launch only for users who have opened the Cast picker before, so the first local-network
        // prompt stays tied to an explicit Cast action.
        if UserDefaults.standard.bool(forKey: Self.discoveryStartedKey) {
            context.discoveryManager.startDiscovery()
        }
        if let session = context.sessionManager.currentCastSession {
            attach(session: session)
        }
    }

    // MARK: - NuvioGoogleCastBridge

    func isAvailable() -> Bool {
        return configured && GCKCastContext.isSharedInstanceInitialized()
    }

    func setListener(listener: NuvioGoogleCastListener?) {
        self.listener = listener
        guard listener != nil else { return }
        // A session can be resumed by the SDK before Kotlin has attached its listener; publish the
        // current state once so Kotlin's CastHost reflects it.
        DispatchQueue.main.async { [weak self] in
            guard let self, self.configured, GCKCastContext.isSharedInstanceInitialized() else { return }
            if self.activeClient != nil || GCKCastContext.sharedInstance().sessionManager.currentCastSession != nil {
                self.publishState()
            }
        }
    }

    func showDevicePicker() {
        onMain { [weak self] in
            self?.restartPickerDiscovery()
        }
    }

    func load(url: String, contentType: String, title: String, subtitle: String?, poster: String?, positionMs: Int64, live: Bool) {
        let pending = PendingLoad(
            url: url,
            contentType: contentType,
            title: title,
            subtitle: subtitle,
            poster: poster,
            positionMs: positionMs,
            live: live
        )
        onMain { [weak self] in
            self?.beginLoad(pending)
        }
    }

    func togglePlayback() {
        onMain { [weak self] in
            guard let self, let client = self.currentClient() else { return }
            let playing: Bool
            if let state = client.mediaStatus?.playerState {
                playing = state == .playing || state == .buffering
            } else {
                playing = self.lastPlaying
            }
            if playing {
                _ = client.pause()
            } else {
                _ = client.play()
            }
        }
    }

    func seekTo(positionMs: Int64) {
        let seconds = max(0.0, Double(positionMs) / 1000.0)
        onMain { [weak self] in
            guard let self, let client = self.currentClient(), !self.lastLive else { return }
            let options = GCKMediaSeekOptions()
            options.interval = seconds
            _ = client.seek(with: options)
        }
    }

    func selectAudio(trackId: Int64) {
        onMain { [weak self] in
            guard let self, let client = self.currentClient(), let status = client.mediaStatus else { return }
            let tracks = status.mediaInformation?.mediaTracks ?? []
            let audioTracks = tracks.filter { $0.type == .audio }
            guard audioTracks.contains(where: { Int64($0.identifier) == trackId }) else { return }
            let current = status.activeTrackIDs ?? []
            let keep = current.filter { active in
                let activeID = active.int64Value
                return !audioTracks.contains(where: { Int64($0.identifier) == activeID })
            }
            _ = client.setActiveTrackIDs(keep + [NSNumber(value: trackId)])
        }
    }

    func stop() {
        onMain { [weak self] in
            guard let self else { return }
            let name = self.activeDeviceName ?? "Cast device"
            self.pendingLoad = nil
            self.pendingDevice = nil
            self.loadRequest = nil
            self.pendingMessage = nil
            self.invalidatePicker()
            self.cleanupSessionState()
            if self.configured, GCKCastContext.isSharedInstanceInitialized() {
                let sessionManager = GCKCastContext.sharedInstance().sessionManager
                if sessionManager.currentCastSession != nil || sessionManager.hasConnectedCastSession() {
                    _ = sessionManager.endSessionAndStopCasting(true)
                }
            }
            // Kotlin already cleared its state; this also clears its "stopping" guard.
            self.listener?.onSessionEnded(deviceName: name, message: nil)
        }
    }

    func setVolume(volume: Float) {
        let clamped: Float = min(max(volume, 0.0), 1.0)
        onMain { [weak self] in
            guard let self, let session = GCKCastContext.sharedInstance().sessionManager.currentCastSession else { return }
            _ = session.setDeviceVolume(clamped)
        }
    }

    func setMuted(muted: Bool) {
        onMain { [weak self] in
            guard let self, let session = GCKCastContext.sharedInstance().sessionManager.currentCastSession else { return }
            _ = session.setDeviceMuted(muted)
        }
    }

    // MARK: - Media loading

    private func beginLoad(_ pending: PendingLoad) {
        pendingLoad = pending
        pendingMessage = nil
        lastLive = pending.live
        guard GCKCastContext.sharedInstance().sessionManager.hasConnectedCastSession(),
              let client = currentClient() else {
            // The session is still connecting; attach(session:) sends the pending load once ready.
            return
        }
        sendLoad(pending, client: client)
    }

    private func sendLoad(_ pending: PendingLoad, client: GCKRemoteMediaClient) {
        pendingLoad = nil
        pendingMessage = nil
        lastLive = pending.live
        guard let mediaURL = URL(string: pending.url),
              let scheme = mediaURL.scheme?.lowercased(),
              scheme == "http" || scheme == "https" else {
            pendingMessage = "This stream can't be cast to this device."
            publishState()
            return
        }
        let metadata = GCKMediaMetadata()
        metadata.setString(pending.title, forKey: kGCKMetadataKeyTitle)
        if let subtitle = pending.subtitle, !subtitle.isEmpty {
            metadata.setString(subtitle, forKey: kGCKMetadataKeySubtitle)
        }
        if let poster = pending.poster, poster.lowercased().hasPrefix("http"), let imageURL = URL(string: poster) {
            metadata.addImage(GCKImage(url: imageURL, width: 480, height: 270))
        }
        let infoBuilder = GCKMediaInformationBuilder(contentURL: mediaURL)
        infoBuilder.streamType = pending.live ? .live : .buffered
        infoBuilder.contentType = pending.contentType
        infoBuilder.metadata = metadata
        let mediaInfo = infoBuilder.build()

        let requestBuilder = GCKMediaLoadRequestDataBuilder()
        requestBuilder.mediaInformation = mediaInfo
        requestBuilder.autoplay = NSNumber(value: true)
        if !pending.live {
            requestBuilder.startTime = max(0.0, Double(pending.positionMs) / 1000.0)
        }
        let request = client.loadMedia(with: requestBuilder.build())
        loadRequest = request
        request.delegate = self
    }

    // MARK: - GCKRequestDelegate

    func requestDidComplete(_ request: GCKRequest) {
        guard request === loadRequest else { return }
        loadRequest = nil
        pendingMessage = nil
        publishState()
    }

    func request(_ request: GCKRequest, didFailWithError error: GCKError) {
        guard request === loadRequest else { return }
        loadRequest = nil
        pendingMessage = "The Cast device couldn't play this one (\(error.localizedDescription))."
        publishState()
    }

    // MARK: - GCKSessionManagerListener

    func sessionManager(_ sessionManager: GCKSessionManager, didStart session: GCKSession) {
        handleSessionStarted(session)
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didResumeSession session: GCKSession) {
        handleSessionStarted(session)
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didEnd session: GCKSession, withError error: Error?) {
        handleSessionEnded(session, message: error?.localizedDescription)
    }

    func sessionManager(_ sessionManager: GCKSessionManager, didFailToStart session: GCKSession, withError error: Error) {
        handleSessionEnded(session, message: error.localizedDescription)
    }

    private func handleSessionStarted(_ session: GCKSession) {
        guard let castSession = session as? GCKCastSession else { return }
        attach(session: castSession)
    }

    private func attach(session: GCKCastSession) {
        let name = deviceName(for: session.device)
        activeDeviceName = name
        let client = session.remoteMediaClient
        if activeClient !== client {
            activeClient?.remove(self)
            activeClient = client
            client?.add(self)
        }
        startProgressTimer()
        if let pending = pendingLoad {
            pendingLoad = nil
            if let client {
                sendLoad(pending, client: client)
                return
            }
        }
        publishState()
    }

    private func handleSessionEnded(_ session: GCKSession?, message: String?) {
        if let id = session?.sessionID {
            if lastEndedSessionID == id { return }
            lastEndedSessionID = id
        }
        let name = activeDeviceName ?? "Cast device"
        let hadState = activeClient != nil || activeDeviceName != nil || pendingLoad != nil || pendingDevice != nil
        cleanupSessionState()
        if let next = pendingDevice {
            pendingDevice = nil
            let nextName = deviceName(for: next)
            activeDeviceName = nextName
            listener?.onConnecting(deviceName: nextName)
            startSession(next)
            return
        }
        guard hadState else { return }
        listener?.onSessionEnded(deviceName: name, message: message)
    }

    private func cleanupSessionState() {
        activeClient?.remove(self)
        activeClient = nil
        activeDeviceName = nil
        progressTimer?.invalidate()
        progressTimer = nil
        pendingLoad = nil
        loadRequest = nil
        pendingMessage = nil
        lastLive = false
        lastPlaying = false
    }

    private func selectDevice(_ device: GCKDevice) {
        guard configured, GCKCastContext.isSharedInstanceInitialized() else { return }
        let name = deviceName(for: device)
        activeDeviceName = name
        lastEndedSessionID = nil
        pendingLoad = nil
        pendingMessage = nil
        lastLive = false
        listener?.onConnecting(deviceName: name)
        let sessionManager = GCKCastContext.sharedInstance().sessionManager
        if let current = sessionManager.currentCastSession {
            if current.device.deviceID == device.deviceID && sessionManager.hasConnectedCastSession() {
                attach(session: current)
                return
            }
            pendingDevice = device
            _ = sessionManager.endSessionAndStopCasting(true)
            return
        }
        startSession(device)
    }

    private func startSession(_ device: GCKDevice) {
        guard configured, GCKCastContext.isSharedInstanceInitialized() else { return }
        let name = deviceName(for: device)
        activeDeviceName = name
        let started = GCKCastContext.sharedInstance().sessionManager.startSession(with: device)
        if !started {
            handleSessionEnded(nil, message: "Couldn't start casting to \(name).")
        }
    }

    // MARK: - GCKRemoteMediaClientListener

    func remoteMediaClient(_ client: GCKRemoteMediaClient, didUpdate mediaStatus: GCKMediaStatus?) {
        guard client === activeClient || client === currentClient() else { return }
        publishState(status: mediaStatus)
    }

    // MARK: - State reporting

    private func startProgressTimer() {
        guard progressTimer == nil else { return }
        let timer = Timer(timeInterval: 1.0, repeats: true) { [weak self] _ in
            self?.publishState()
        }
        RunLoop.main.add(timer, forMode: .common)
        progressTimer = timer
    }

    private func publishState(status: GCKMediaStatus? = nil) {
        guard Thread.isMainThread else {
            DispatchQueue.main.async { [weak self] in self?.publishState() }
            return
        }
        guard configured, GCKCastContext.isSharedInstanceInitialized() else { return }
        let session = GCKCastContext.sharedInstance().sessionManager.currentCastSession
        guard activeClient != nil || session != nil else { return }
        let client = activeClient ?? session?.remoteMediaClient
        let deviceName = activeDeviceName ?? session.map { self.deviceName(for: $0.device) } ?? "Cast device"
        let mediaStatus = status ?? client?.mediaStatus
        let playerState = mediaStatus?.playerState
        let playing = playerState == .playing || playerState == .buffering
        lastPlaying = playing
        let rawPosition = client?.approximateStreamPosition() ?? mediaStatus?.streamPosition ?? 0
        let positionMs: Int64 = rawPosition.isFinite && rawPosition > 0 ? Int64((rawPosition * 1000.0).rounded()) : 0
        let rawDuration = mediaStatus?.mediaInformation?.streamDuration ?? 0
        let durationMs: Int64 = rawDuration.isFinite && rawDuration > 0 ? Int64((rawDuration * 1000.0).rounded()) : 0

        let tracks = mediaStatus?.mediaInformation?.mediaTracks ?? []
        let audioTracks = tracks.filter { $0.type == .audio }
        let activeIds = mediaStatus?.activeTrackIDs ?? []
        var payload: [[String: Any]] = []
        var activeAudioId: Int64 = -1
        for (index, track) in audioTracks.enumerated() {
            let trackID = Int64(track.identifier)
            let rawName = track.name?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let rawLanguage = track.languageCode?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            let name: String
            if !rawName.isEmpty {
                name = rawName
            } else if !rawLanguage.isEmpty {
                name = rawLanguage
            } else {
                name = "Track \(index + 1)"
            }
            payload.append(["id": NSNumber(value: trackID), "name": name])
            if activeAudioId < 0 && activeIds.contains(where: { Int64($0.int64Value) == trackID }) {
                activeAudioId = trackID
            }
        }

        let volume: Float = min(max(session?.currentDeviceVolume ?? mediaStatus?.volume ?? 1.0, 0.0), 1.0)
        let muted = session?.currentDeviceMuted ?? mediaStatus?.isMuted ?? false
        var state: [String: Any] = [
            "deviceName": deviceName,
            "playing": playing,
            "positionMs": NSNumber(value: positionMs),
            "durationMs": NSNumber(value: durationMs),
            "volume": NSNumber(value: volume),
            "muted": muted,
            "tracks": payload,
            "activeAudioId": NSNumber(value: activeAudioId),
        ]
        if let message = pendingMessage {
            state["message"] = message
        }
        guard let data = try? JSONSerialization.data(withJSONObject: state, options: []),
              let stateJson = String(data: data, encoding: .utf8) else { return }
        listener?.onStateChanged(stateJson: stateJson)
    }

    // MARK: - Device picker

    private func restartPickerDiscovery() {
        guard configured, GCKCastContext.isSharedInstanceInitialized() else { return }
        pickerGeneration += 1
        let generation = pickerGeneration
        pickerPollTimer?.invalidate()
        pickerPollTimer = nil
        if let existing = pickerAlert {
            pickerAlert = nil
            if existing.presentingViewController != nil {
                existing.dismiss(animated: false, completion: nil)
            }
        }
        UserDefaults.standard.set(true, forKey: Self.discoveryStartedKey)
        GCKCastContext.sharedInstance().discoveryManager.startDiscovery()
        // Let any previous alert finish dismissing before presenting the searching alert.
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.35) { [weak self] in
            guard let self, self.pickerGeneration == generation else { return }
            self.presentSearchingAlert(generation: generation, startedAt: Date())
        }
    }

    private func presentSearchingAlert(generation: Int, startedAt: Date) {
        guard configured, GCKCastContext.isSharedInstanceInitialized() else { return }
        guard let presenter = topViewController() else { return }
        let discovery = GCKCastContext.sharedInstance().discoveryManager
        discovery.startDiscovery()
        let searching = UIAlertController(
            title: "Searching for Chromecast…",
            message: "Looking for Google Cast devices on your Wi-Fi.",
            preferredStyle: .alert
        )
        searching.addAction(UIAlertAction(title: "Cancel", style: .cancel) { [weak self] _ in
            guard let self else { return }
            self.invalidatePickerAlertOnly(searching)
            self.pickerPollTimer?.invalidate()
            self.pickerPollTimer = nil
        })
        pickerAlert = searching
        presenter.present(searching, animated: true, completion: nil)

        let timer = Timer(timeInterval: 0.25, repeats: true) { [weak self] _ in
            guard let self, self.pickerGeneration == generation else { return }
            if discovery.hasDiscoveredDevices || Date().timeIntervalSince(startedAt) >= 4.0 {
                self.pickerPollTimer?.invalidate()
                self.pickerPollTimer = nil
                self.finishSearching(searching: searching, generation: generation)
            }
        }
        RunLoop.main.add(timer, forMode: .common)
        pickerPollTimer = timer
    }

    private func finishSearching(searching: UIAlertController, generation: Int) {
        guard pickerGeneration == generation else { return }
        let presentDevices = { [weak self] in
            guard let self, self.pickerGeneration == generation else { return }
            self.presentDevicesAlert(generation: generation)
        }
        if searching.presentingViewController != nil {
            searching.dismiss(animated: true, completion: presentDevices)
            if pickerAlert === searching { pickerAlert = nil }
        } else {
            if pickerAlert === searching { pickerAlert = nil }
            presentDevices()
        }
    }

    private func presentDevicesAlert(generation: Int) {
        guard pickerGeneration == generation else { return }
        guard configured, GCKCastContext.isSharedInstanceInitialized() else { return }
        guard let presenter = topViewController() else { return }
        let discovery = GCKCastContext.sharedInstance().discoveryManager
        let devices: [GCKDevice] = (0..<discovery.deviceCount).map { discovery.device(at: $0) }
        let alert = UIAlertController(
            title: devices.isEmpty ? "No Chromecast devices found" : "Choose a Chromecast",
            message: devices.isEmpty ? "Check that the TV and phone are on the same Wi-Fi network." : nil,
            preferredStyle: .alert
        )
        for device in devices {
            let title = deviceName(for: device)
            alert.addAction(UIAlertAction(title: title, style: .default) { [weak self] _ in
                guard let self else { return }
                self.invalidatePickerAlertOnly(alert)
                self.selectDevice(device)
            })
        }
        alert.addAction(UIAlertAction(title: "Rescan", style: .default) { [weak self] _ in
            guard let self else { return }
            self.invalidatePickerAlertOnly(alert)
            self.restartPickerDiscovery()
        })
        alert.addAction(UIAlertAction(title: "Close", style: .cancel) { [weak self] _ in
            guard let self else { return }
            self.invalidatePickerAlertOnly(alert)
            self.pickerGeneration += 1
            self.pickerPollTimer?.invalidate()
            self.pickerPollTimer = nil
        })
        pickerAlert = alert
        presenter.present(alert, animated: true, completion: nil)
    }

    private func invalidatePickerAlertOnly(_ alert: UIAlertController) {
        if pickerAlert === alert { pickerAlert = nil }
    }

    private func invalidatePicker() {
        pickerGeneration += 1
        pickerPollTimer?.invalidate()
        pickerPollTimer = nil
        if let alert = pickerAlert {
            pickerAlert = nil
            if alert.presentingViewController != nil {
                alert.dismiss(animated: false, completion: nil)
            }
        }
    }

    // MARK: - Helpers

    private func onMain(_ work: @escaping () -> Void) {
        if Thread.isMainThread {
            work()
        } else {
            DispatchQueue.main.async(execute: work)
        }
    }

    private func currentClient() -> GCKRemoteMediaClient? {
        if let client = activeClient, client.connected {
            return client
        }
        return GCKCastContext.sharedInstance().sessionManager.currentCastSession?.remoteMediaClient
    }

    private func deviceName(for device: GCKDevice) -> String {
        let name = device.friendlyName?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return name.isEmpty ? "Cast device" : name
    }

    private func topViewController() -> UIViewController? {
        let windows = UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .flatMap { $0.windows }
        guard let window = windows.first(where: { $0.isKeyWindow }) ?? windows.first else { return nil }
        var controller = window.rootViewController
        while let presented = controller?.presentedViewController {
            controller = presented
        }
        return controller
    }
}
