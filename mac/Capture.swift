import CoreImage
import ScreenCaptureKit

final class Capture: NSObject, SCStreamDelegate, SCStreamOutput {
    private let frames = DispatchQueue(label: "AirDesk.frames", qos: .userInitiated)
    private let context = CIContext(options: [.cacheIntermediates: false])
    private let colorSpace = CGColorSpace(name: CGColorSpace.sRGB)!
    private let server: Server
    private var stream: SCStream!
    private let stopped: () -> Void

    init(display: SCDisplay, excluding apps: [SCRunningApplication], server: Server, size: CGSize,
         stopped: @escaping () -> Void) throws {
        self.server = server
        self.stopped = stopped
        let filter = SCContentFilter(display: display, excludingApplications: apps, exceptingWindows: [])
        let configuration = SCStreamConfiguration()
        configuration.width = Int(size.width)
        configuration.height = Int(size.height)
        configuration.minimumFrameInterval = CMTime(value: 1, timescale: 30)
        configuration.queueDepth = 3
        configuration.pixelFormat = kCVPixelFormatType_32BGRA
        configuration.showsCursor = true
        configuration.capturesAudio = false
        super.init()
        stream = SCStream(filter: filter, configuration: configuration, delegate: self)
        try stream.addStreamOutput(self, type: .screen, sampleHandlerQueue: frames)
    }

    func start() async throws {
        try await stream.startCapture()
    }

    func stop() {
        stream.stopCapture { _ in }
    }

    func stream(_ stream: SCStream, didStopWithError error: Error) {
        stopped()
    }

    func stream(_ stream: SCStream, didOutputSampleBuffer sampleBuffer: CMSampleBuffer, of type: SCStreamOutputType) {
        guard type == .screen, sampleBuffer.isValid,
              let attachments = CMSampleBufferGetSampleAttachmentsArray(sampleBuffer, createIfNecessary: false)
                as? [[SCStreamFrameInfo: Any]],
              let raw = attachments.first?[.status] as? Int,
              let status = SCFrameStatus(rawValue: raw) else { return }
        switch status {
        case .blank, .suspended, .stopped:
            stopped()
            return
        case .complete, .started:
            break
        default:
            return
        }
        guard let buffer = sampleBuffer.imageBuffer else { return }
        let image = CIImage(cvPixelBuffer: buffer)
        let options = [CIImageRepresentationOption(rawValue: kCGImageDestinationLossyCompressionQuality as String): 0.78]
        if let data = context.jpegRepresentation(of: image, colorSpace: colorSpace, options: options) {
            server.publish(data)
        }
    }
}
