import UIKit
import CoreImage

enum HdrFusionProcessor {
    private static let ciContext = CIContext(options: [
        .workingColorSpace: CGColorSpaceCreateDeviceRGB(),
        .outputColorSpace: CGColorSpaceCreateDeviceRGB()
    ])

    static func processImage(
        _ image: UIImage,
        aspectRatio: AspectRatioOption,
        photoResolution: PhotoResolutionOption,
        hdrEnabled: Bool
    ) -> UIImage {
        let upright = normalizedUpImage(image)
        let cropped = cropForAspectRatio(upright, aspect: aspectRatio)
        let resized = resizeIfNeeded(cropped, maxLongEdge: photoResolution.maxLongEdge)

        guard let cgInput = resized.cgImage else { return resized }
        var ciImg = CIImage(cgImage: cgInput)

        // Subtle computational tone balance with strong highlight protection for skin & sky
        if let highlightShadow = CIFilter(name: "CIHighlightShadowAdjust") {
            highlightShadow.setValue(ciImg, forKey: kCIInputImageKey)
            highlightShadow.setValue(hdrEnabled ? 0.28 : 0.12, forKey: "inputShadowAmount")
            highlightShadow.setValue(hdrEnabled ? 0.72 : 0.85, forKey: "inputHighlightAmount")
            if let out = highlightShadow.outputImage {
                ciImg = out
            }
        }

        if let vibrance = CIFilter(name: "CIVibrance") {
            vibrance.setValue(ciImg, forKey: kCIInputImageKey)
            vibrance.setValue(hdrEnabled ? 0.14 : 0.08, forKey: "inputAmount")
            if let out = vibrance.outputImage {
                ciImg = out
            }
        }

        if let sharpen = CIFilter(name: "CISharpenLuminance") {
            sharpen.setValue(ciImg, forKey: kCIInputImageKey)
            sharpen.setValue(hdrEnabled ? 0.36 : 0.24, forKey: kCIInputSharpnessKey)
            if let out = sharpen.outputImage {
                ciImg = out
            }
        }

        guard let cgOut = ciContext.createCGImage(ciImg, from: ciImg.extent) else {
            return resized
        }
        return UIImage(cgImage: cgOut, scale: 1.0, orientation: .up)
    }

    static func normalizedUpImage(_ image: UIImage) -> UIImage {
        if image.imageOrientation == .up { return image }
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        return UIGraphicsImageRenderer(size: image.size, format: format).image { _ in
            image.draw(in: CGRect(origin: .zero, size: image.size))
        }
    }

    static func cropForAspectRatio(_ image: UIImage, aspect: AspectRatioOption) -> UIImage {
        guard let cg = image.cgImage, let targetPortrait = aspect.targetPortraitAspect else {
            return image
        }
        let w = CGFloat(cg.width)
        let h = CGFloat(cg.height)
        let targetAspect = w > h ? (1.0 / targetPortrait) : targetPortrait
        let curAspect = w / h

        if abs(curAspect - targetAspect) < 0.02 { return image }

        let cropRect: CGRect
        if curAspect > targetAspect {
            let newW = (h * targetAspect).rounded()
            cropRect = CGRect(x: ((w - newW) / 2.0).rounded(), y: 0, width: newW, height: h)
        } else {
            let newH = (w / targetAspect).rounded()
            cropRect = CGRect(x: 0, y: ((h - newH) / 2.0).rounded(), width: w, height: newH)
        }

        guard let cropped = cg.cropping(to: cropRect) else { return image }
        return UIImage(cgImage: cropped, scale: 1.0, orientation: .up)
    }

    static func resizeIfNeeded(_ image: UIImage, maxLongEdge: CGFloat?) -> UIImage {
        guard let maxEdge = maxLongEdge else { return image }
        let w = image.size.width
        let h = image.size.height
        let curMax = max(w, h)
        guard curMax > maxEdge else { return image }
        let ratio = maxEdge / curMax
        let newSize = CGSize(width: (w * ratio).rounded(), height: (h * ratio).rounded())
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1.0
        return UIGraphicsImageRenderer(size: newSize, format: format).image { _ in
            image.draw(in: CGRect(origin: .zero, size: newSize))
        }
    }
}
