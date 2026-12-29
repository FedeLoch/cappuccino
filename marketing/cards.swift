// Draws the store and social pictures: swift marketing/cards.swift
// Run it from the repository's folder. Text is in Georgia, which macOS has.
import AppKit

let cream = "#F6EFE3", espresso = "#2A1D16", cocoa = "#6B4226", accent = "#D85A30", gold = "#FAC775"
let dropPath = "M0,-50C0,-50 -34,-8 -34,14C-34,36 -18,46 0,46C18,46 34,36 34,14C34,-8 0,-50 0,-50Z"

/// The coffee drop, as in web/companion.js, 100 units tall around its middle.
func drop(_ x: Double, _ y: Double, _ scale: Double, happy: Bool = false, line: String = "#4A2C1A") -> String {
    let eyes = happy
        ? "<path d='M-18,15a5.5,5.5 0 0 1 11,0M7,15a5.5,5.5 0 0 1 11,0' fill='none' stroke='\(cream)' stroke-width='3.5' stroke-linecap='round'/>"
        : "<circle cx='-13' cy='14' r='4.7' fill='\(cream)'/><circle cx='13' cy='14' r='4.7' fill='\(cream)'/>"
    return """
    <g transform='translate(\(x) \(y)) scale(\(scale))'>
      <path d='\(dropPath)' fill='\(cocoa)'/>
      <path d='M0,-50C0,-50 -17,-29 -26.6,-9.5L-24,-15Q-15,-3 -7,-11Q2,3 9,-12Q17,-2 24,-15L26.6,-9.5C17,-29 0,-50 0,-50Z' fill='\(cream)'/>
      <path d='\(dropPath)' fill='none' stroke='\(line)' stroke-width='3.5' stroke-linejoin='round'/>
      <circle cx='-22' cy='24' r='4.5' fill='\(accent)' opacity='0.35'/><circle cx='22' cy='24' r='4.5' fill='\(accent)' opacity='0.35'/>
      \(eyes)
      <path d='M-7,24Q0,32 7,24' fill='none' stroke='\(cream)' stroke-width='3.5' stroke-linecap='round'/>
    </g>
    """
}

func steam(_ x: Double, _ y: Double, _ scale: Double) -> String {
    "<g transform='translate(\(x) \(y)) scale(\(scale))' fill='none' stroke='#C69A6B' stroke-width='4' stroke-linecap='round'>"
        + "<path d='M-8,0c-7,-7 7,-11 0,-20'/><path d='M8,0c-7,-7 7,-11 0,-20'/></g>"
}

func text(_ words: String, _ x: Double, _ y: Double, _ size: Double, _ color: String = espresso, _ anchor: String = "middle") -> String {
    "<text x='\(x)' y='\(y)' font-family='Georgia' font-size='\(size)' fill='\(color)' text-anchor='\(anchor)'>\(words)</text>"
}

struct Shot { var file: String; var frame: CGRect }

func card(_ file: String, _ width: Int, _ height: Int, background: String = cream, shots: [Shot] = [], _ body: String) {
    let context = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                            space: CGColorSpace(name: CGColorSpace.sRGB)!, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
    let all = CGRect(x: 0, y: 0, width: width, height: height)
    func layer(_ inside: String) {
        let svg = "<svg xmlns='http://www.w3.org/2000/svg' width='\(width)' height='\(height)' viewBox='0 0 \(width) \(height)'>\(inside)</svg>"
        guard let image = NSImage(data: Data(svg.utf8)) else { fatalError("Couldn't draw \(file)") }
        NSGraphicsContext.saveGraphicsState()
        NSGraphicsContext.current = NSGraphicsContext(cgContext: context, flipped: false)
        image.draw(in: all)
        NSGraphicsContext.restoreGraphicsState()
    }
    layer("<rect width='\(width)' height='\(height)' fill='\(background)'/>")
    for shot in shots {
        let image = NSBitmapImageRep(data: try! Data(contentsOf: URL(fileURLWithPath: shot.file)))!.cgImage!
        let place = CGRect(x: shot.frame.minX, y: CGFloat(height) - shot.frame.maxY, width: shot.frame.width, height: shot.frame.height)
        let rounded = CGPath(roundedRect: place, cornerWidth: 22, cornerHeight: 22, transform: nil)
        context.saveGState()
        context.setShadow(offset: CGSize(width: 0, height: -14), blur: 40, color: CGColor(red: 0.16, green: 0.11, blue: 0.09, alpha: 0.35))
        context.addPath(rounded)
        context.setFillColor(CGColor(red: 0.17, green: 0.17, blue: 0.16, alpha: 1))
        context.fillPath()
        context.restoreGState()
        context.saveGState()
        context.addPath(rounded)
        context.clip()
        context.interpolationQuality = .high
        context.draw(image, in: place)
        context.restoreGState()
    }
    layer(body)
    let png = NSBitmapImageRep(cgImage: context.makeImage()!).representation(using: .png, properties: [:])!
    try! png.write(to: URL(fileURLWithPath: file))
    print(file)
}

// The app icon, as ic_launcher_foreground.xml.
func icon(_ size: Double) -> String {
    """
    <g transform='translate(\(size / 2) \(size / 2 + size * 0.012)) scale(\(size / 132))'>
      <path d='\(dropPath)' fill='\(cream)'/>
      <circle cx='-21' cy='21' r='5' fill='#F3C9B2'/><circle cx='21' cy='21' r='5' fill='#F3C9B2'/>
      <circle cx='-12' cy='13.5' r='5.5' fill='\(espresso)'/><circle cx='12' cy='13.5' r='5.5' fill='\(espresso)'/>
      <path d='M-9,25Q0,34 9,25' fill='none' stroke='\(espresso)' stroke-width='4.5' stroke-linecap='round'/>
    </g>
    """
}
card("marketing/icon-512.png", 512, 512, background: accent, icon(512))
card("docs/icon.png", 192, 192, background: accent, icon(192))

let lake = "docs/screenshots/companion-note.jpg"
card("marketing/banner-1024x500.png", 1024, 500, shots: [Shot(file: lake, frame: CGRect(x: 520, y: 70, width: 600, height: 400))],
     drop(120, 150, 1.25) + text("Cappuccino", 60, 300, 72, espresso, "start") + text("Draw with a little companion", 62, 350, 27, cocoa, "start")
        + text("Free · No ads", 62, 392, 21, cocoa, "start"))
card("docs/assets/share.png", 1200, 630, shots: [Shot(file: lake, frame: CGRect(x: 600, y: 95, width: 690, height: 460))],
     drop(140, 190, 1.55) + text("Cappuccino", 66, 380, 86, espresso, "start") + text("Draw with a little companion", 70, 440, 33, cocoa, "start")
        + text("Free · No ads", 70, 490, 25, cocoa, "start"))
card("marketing/carousel-1-meet.png", 1080, 1350,
     steam(540, 270, 2.6) + drop(540, 640, 6.4) + text("Meet your art companion", 540, 1080, 72) + text("A little friend who lives in your drawing app", 540, 1165, 39, cocoa))
card("marketing/carousel-2-notes.png", 1080, 1350,
     text("It looks at your art", 540, 210, 78) + text("and leaves small notes", 540, 300, 50, cocoa)
        + "<path d='M170,400h740a40,40 0 0 1 40,40v210a40,40 0 0 1 -40,40H400l-85,80l14,-80H170a40,40 0 0 1 -40,-40v-210a40,40 0 0 1 40,-40Z' fill='#2C2C2A'/>"
        + text("Try keeping one main hue", 540, 520, 48, "#F1EFE8") + text("and two supporting ones.", 540, 595, 48, "#F1EFE8")
        + drop(290, 990, 3.2) + "<circle cx='430' cy='850' r='24' fill='\(gold)'/>"
        + text("No internet needed.", 770, 980, 40) + text("It all stays on your tablet.", 770, 1040, 36, cocoa))
card("marketing/carousel-3-canvas.png", 1080, 1350, shots: [Shot(file: lake, frame: CGRect(x: 60, y: 400, width: 960, height: 640))],
     text("It points right at the canvas", 540, 210, 70) + text("One tap and you can act on it", 540, 295, 44, cocoa) + text("Real screen from Cappuccino", 540, 1130, 34, cocoa))
let hands = [420.0, 560.0].map { "<ellipse cx='680' cy='\($0 + 20)' rx='30' ry='20' fill='\(cocoa)' stroke='#4A2C1A' stroke-width='5'/>" }.joined()
card("marketing/carousel-4-hide.png", 1080, 1350,
     drop(770, 490, 3.9) + "<rect x='110' y='420' width='570' height='190' rx='95' fill='#E9DDCB'/>"
        + (0..<4).map { "<circle cx='\(215 + $0 * 115)' cy='515' r='32' fill='none' stroke='\(cocoa)' stroke-width='10'/>" }.joined()
        + hands + text("Need some quiet?", 540, 980, 78) + text("It hides and peeks until you call it back", 540, 1070, 42, cocoa))
card("marketing/story-new-friend.png", 1080, 1920,
     steam(540, 520, 2.6) + drop(540, 880, 6, happy: true)
        + "<path d='M850,590c-40,-28 -46,-62 -18,-68c12,-2 18,8 18,14c0,-6 6,-16 18,-14c28,6 22,40 -18,68Z' fill='\(accent)'/>"
        + text("Your drawing app", 540, 1370, 80) + text("just got a friend", 540, 1470, 80) + text("Cappuccino · Free · No ads", 540, 1590, 42, cocoa))
