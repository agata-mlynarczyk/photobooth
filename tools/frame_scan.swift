import Foundation
import CoreGraphics
import ImageIO

let path = CommandLine.arguments.dropFirst().first ?? "assets/frame.png"
let url = URL(fileURLWithPath: path)

guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
      let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else {
    fatalError("Failed to load \(path)")
}

let width = image.width
let height = image.height
let bytesPerPixel = 4
let bytesPerRow = width * bytesPerPixel
let colorSpace = CGColorSpaceCreateDeviceRGB()
var pixels = [UInt8](repeating: 0, count: bytesPerRow * height)

guard let context = CGContext(
    data: &pixels,
    width: width,
    height: height,
    bitsPerComponent: 8,
    bytesPerRow: bytesPerRow,
    space: colorSpace,
    bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue
) else {
    fatalError("Failed to create CGContext")
}

context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))

func alphaAt(x: Int, yFromTop: Int) -> UInt8 {
    let y = height - 1 - yFromTop
    return pixels[y * bytesPerRow + x * bytesPerPixel + 3]
}

func flatIndex(_ x: Int, _ y: Int) -> Int {
    y * width + x
}

let threshold = 10
var visited = Array(repeating: false, count: width * height)
var rectangles: [(minX: Int, minY: Int, maxX: Int, maxY: Int, count: Int)] = []

for y in 0..<height {
    for x in 0..<width {
        let start = flatIndex(x, y)
        if visited[start] {
            continue
        }
        visited[start] = true
        if alphaAt(x: x, yFromTop: y) > threshold {
            continue
        }

        var queue: [(Int, Int)] = [(x, y)]
        var queueIndex = 0
        var minX = x
        var minY = y
        var maxX = x
        var maxY = y
        var count = 0

        while queueIndex < queue.count {
            let (currentX, currentY) = queue[queueIndex]
            queueIndex += 1
            count += 1

            minX = min(minX, currentX)
            minY = min(minY, currentY)
            maxX = max(maxX, currentX)
            maxY = max(maxY, currentY)

            let neighbors = [
                (currentX + 1, currentY),
                (currentX - 1, currentY),
                (currentX, currentY + 1),
                (currentX, currentY - 1),
            ]

            for (nextX, nextY) in neighbors where nextX >= 0 && nextX < width && nextY >= 0 && nextY < height {
                let neighborIndex = flatIndex(nextX, nextY)
                if visited[neighborIndex] {
                    continue
                }
                visited[neighborIndex] = true
                if alphaAt(x: nextX, yFromTop: nextY) <= threshold {
                    queue.append((nextX, nextY))
                }
            }
        }

        rectangles.append((minX, minY, maxX, maxY, count))
    }
}

print("size \(width)x\(height)")
for rectangle in rectangles.sorted(by: { $0.count > $1.count }).prefix(12) {
    let width = rectangle.maxX - rectangle.minX + 1
    let height = rectangle.maxY - rectangle.minY + 1
    print("rect x=\(rectangle.minX) y=\(rectangle.minY) w=\(width) h=\(height) count=\(rectangle.count)")
}
