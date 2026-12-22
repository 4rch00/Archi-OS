import Foundation
import UIKit
import QuartzCore
import CoreVideo
import Metal

class MetalLayer: CAMetalLayer {
    weak var pictureInPictureSink: PlayerPictureInPictureController?
    private let pictureInPictureLock = NSLock()
    private var consumesVideo = false
    private var presentationGeneration: UInt = 0
    private var presentationObserver: (generation: UInt, callback: (TimeInterval) -> Void)?

    func observeNextPresentedDrawable(_ callback: @escaping (TimeInterval) -> Void) {
        pictureInPictureLock.lock()
        presentationGeneration &+= 1
        presentationObserver = (presentationGeneration, callback)
        pictureInPictureLock.unlock()
    }

    func cancelPresentationObserver() {
        pictureInPictureLock.lock()
        presentationGeneration &+= 1
        presentationObserver = nil
        pictureInPictureLock.unlock()
    }

    /// Smallest drawable size the view needs. mpv/MoltenVK may request a smaller size during
    /// layout or resizes; keeping the view's backing size avoids a collapsed or frozen picture.
    var preferredDrawableSize: CGSize?
    var onPreferredDrawableSizeRestored: ((CGSize, CGSize) -> Void)?

    /// CAMetalLayer must only be mutated on the main thread. mpv's video output thread sets
    /// several layer properties during video output init/reconfiguration; applying them directly
    /// off-main can leave Core Animation presenting the same frame forever (audio keeps playing).
    private func applyOnMain(_ change: @escaping () -> Void) {
        if Thread.isMainThread {
            change()
        } else {
            DispatchQueue.main.async(execute: change)
        }
    }

    override var drawableSize: CGSize {
        get { return super.drawableSize }
        set {
            guard Int(newValue.width) > 1 && Int(newValue.height) > 1 else { return }
            var target = newValue
            if let preferred = preferredDrawableSize,
               newValue.width < preferred.width || newValue.height < preferred.height {
                target = preferred
                onPreferredDrawableSizeRestored?(newValue, preferred)
            }
            if !Thread.isMainThread && super.drawableSize == target { return }
            applyOnMain { super.drawableSize = target }
        }
    }

    override var pixelFormat: MTLPixelFormat {
        get { return super.pixelFormat }
        set {
            if !Thread.isMainThread && super.pixelFormat == newValue { return }
            applyOnMain { super.pixelFormat = newValue }
        }
    }

    override var colorspace: CGColorSpace? {
        get { return super.colorspace }
        set {
            if !Thread.isMainThread && super.colorspace === newValue { return }
            applyOnMain { super.colorspace = newValue }
        }
    }

    override var framebufferOnly: Bool {
        get { return super.framebufferOnly }
        set {
            if !Thread.isMainThread && super.framebufferOnly == newValue { return }
            applyOnMain { super.framebufferOnly = newValue }
        }
    }

    override var maximumDrawableCount: Int {
        get { return super.maximumDrawableCount }
        set {
            if !Thread.isMainThread && super.maximumDrawableCount == newValue { return }
            applyOnMain { super.maximumDrawableCount = newValue }
        }
    }

    override var device: MTLDevice? {
        get { return super.device }
        set {
            if !Thread.isMainThread && super.device === newValue { return }
            applyOnMain { super.device = newValue }
        }
    }

    override var presentsWithTransaction: Bool {
        get { return super.presentsWithTransaction }
        set {
            if !Thread.isMainThread && super.presentsWithTransaction == newValue { return }
            applyOnMain { super.presentsWithTransaction = newValue }
        }
    }

    override var allowsNextDrawableTimeout: Bool {
        get { return super.allowsNextDrawableTimeout }
        set {
            if !Thread.isMainThread && super.allowsNextDrawableTimeout == newValue { return }
            applyOnMain { super.allowsNextDrawableTimeout = newValue }
        }
    }

    override var isOpaque: Bool {
        get { return super.isOpaque }
        set {
            if !Thread.isMainThread && super.isOpaque == newValue { return }
            applyOnMain { super.isOpaque = newValue }
        }
    }

    override var contentsScale: CGFloat {
        get { return super.contentsScale }
        set {
            if !Thread.isMainThread && super.contentsScale == newValue { return }
            applyOnMain { super.contentsScale = newValue }
        }
    }

    override var contentsGravity: CALayerContentsGravity {
        get { return super.contentsGravity }
        set {
            if !Thread.isMainThread && super.contentsGravity == newValue { return }
            applyOnMain { super.contentsGravity = newValue }
        }
    }

    override var magnificationFilter: CALayerContentsFilter {
        get { return super.magnificationFilter }
        set {
            if !Thread.isMainThread && super.magnificationFilter == newValue { return }
            applyOnMain { super.magnificationFilter = newValue }
        }
    }

    override var minificationFilter: CALayerContentsFilter {
        get { return super.minificationFilter }
        set {
            if !Thread.isMainThread && super.minificationFilter == newValue { return }
            applyOnMain { super.minificationFilter = newValue }
        }
    }

    override var edrMetadata: CAEDRMetadata? {
        get { return super.edrMetadata }
        set {
            if !Thread.isMainThread && super.edrMetadata === newValue { return }
            applyOnMain { super.edrMetadata = newValue }
        }
    }

    override var wantsExtendedDynamicRangeContent: Bool {
        get { return super.wantsExtendedDynamicRangeContent }
        set {
            if !Thread.isMainThread && super.wantsExtendedDynamicRangeContent == newValue { return }
            applyOnMain { super.wantsExtendedDynamicRangeContent = newValue }
        }
    }

    override func nextDrawable() -> CAMetalDrawable? {
        pictureInPictureLock.lock()
        let generation = presentationObserver?.generation
        pictureInPictureLock.unlock()
        // Return the same drawable that MoltenVK would normally acquire.
        let drawable = super.nextDrawable()
        guard let drawable, let generation else { return drawable }
        pictureInPictureLock.lock()
        let observer = presentationObserver?.generation == generation ? presentationObserver : nil
        if observer != nil { presentationObserver = nil }
        pictureInPictureLock.unlock()
        if let observer {
            let notify: (TimeInterval) -> Void = { [weak self] time in
                DispatchQueue.main.async { [weak self] in
                    guard let self else { return }
                    self.pictureInPictureLock.lock()
                    let current = self.presentationGeneration == generation
                    self.pictureInPictureLock.unlock()
                    if current { observer.callback(time) }
                }
            }
#if targetEnvironment(simulator)
            notify(CACurrentMediaTime())
#else
            drawable.addPresentedHandler { notify($0.presentedTime) }
#endif
        }
        return drawable
    }

    @objc var nuvioPiPConsumesVideo: Bool {
        get {
            pictureInPictureLock.lock()
            defer { pictureInPictureLock.unlock() }
            return consumesVideo
        }
        set {
            pictureInPictureLock.lock()
            consumesVideo = newValue
            pictureInPictureLock.unlock()
        }
    }

    @objc func nuvioEnqueuePiPFrame(_ pixelBuffer: CVPixelBuffer, presentationTime: Double, isPictureInPictureFrame: Bool) {
        pictureInPictureSink?.submit(pixelBuffer, pts: presentationTime, isPictureInPictureFrame: isPictureInPictureFrame)
    }

    /// Newer libmpv builds pass optional Dolby Vision RPU metadata for PiP; the inline PiP
    /// pipeline in this app does not use it, so forward the frame without metadata.
    @objc func nuvioEnqueuePiPFrame(
        _ pixelBuffer: CVPixelBuffer,
        presentationTime: Double,
        isPictureInPictureFrame: Bool,
        doviMetadata: Data?
    ) {
        nuvioEnqueuePiPFrame(
            pixelBuffer,
            presentationTime: presentationTime,
            isPictureInPictureFrame: isPictureInPictureFrame
        )
    }
}
