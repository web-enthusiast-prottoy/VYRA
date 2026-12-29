// Render the shared prism on a rounded tile for the macOS Dock.
import AppKit

let mark = NSImage(contentsOfFile: CommandLine.arguments[1])!
let bitmap = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: 1024, pixelsHigh: 1024,
    bitsPerSample: 8, samplesPerPixel: 4, hasAlpha: true, isPlanar: false,
    colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
NSGraphicsContext.saveGraphicsState()
NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: bitmap)
let tile = NSBezierPath(roundedRect: NSRect(x: 98, y: 98, width: 828, height: 828),
                        xRadius: 186, yRadius: 186)
NSGradient(starting: NSColor(srgbRed: 0.29, green: 0.30, blue: 0.60, alpha: 1),
           ending: NSColor(srgbRed: 0.05, green: 0.05, blue: 0.16, alpha: 1))!.draw(in: tile, angle: -65)
NSColor(white: 1, alpha: 0.35).setStroke()
tile.lineWidth = 4
tile.stroke()
mark.draw(in: NSRect(x: 190, y: 190, width: 644, height: 644))
NSGraphicsContext.restoreGraphicsState()
try bitmap.representation(using: .png, properties: [:])!.write(to: URL(fileURLWithPath: CommandLine.arguments[2]))
