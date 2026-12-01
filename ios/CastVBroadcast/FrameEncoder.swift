import CoreImage
import CoreVideo
import Foundation
import ImageIO

/// Downscales a ReplayKit pixel buffer, applies its orientation and encodes JPEG on the GPU.
final class FrameEncoder {
    private let context = CIContext(options: [.cacheIntermediates: false])
    private let colorSpace = CGColorSpaceCreateDeviceRGB()
    private let maxSize: CGFloat
    private let quality: Double

    init(maxSize: CGFloat, quality: Double) {
        self.maxSize = maxSize
        self.quality = quality
    }

    func encode(_ pixelBuffer: CVPixelBuffer, orientation: CGImagePropertyOrientation) -> Data? {
        var image = CIImage(cvPixelBuffer: pixelBuffer).oriented(orientation)
        let extent = image.extent
        let scale = min(1, maxSize / max(extent.width, extent.height))
        if scale < 1 {
            image = image.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        }
        image = image.transformed(by: CGAffineTransform(translationX: -image.extent.origin.x, y: -image.extent.origin.y))
        let key = CIImageRepresentationOption(rawValue: kCGImageDestinationLossyCompressionQuality as String)
        return context.jpegRepresentation(of: image, colorSpace: colorSpace, options: [key: quality])
    }
}
