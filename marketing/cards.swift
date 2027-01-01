// Draws the store and social pictures: swift marketing/cards.swift
// Run it from the repository's folder. Text is in Georgia, which macOS has.
import AppKit

let cream = "#F1EFE8", espresso = "#2A1D16", cocoa = "#6B4226", accent = "#D85A30", gold = "#FAC775"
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

/// A picture on a card. A bare one has no frame or shadow, for renders that share the card's background.
struct Shot { var file: String; var frame: CGRect; var bare = false }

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
        if shot.bare {
            context.interpolationQuality = .high
            context.draw(image, in: place)
            continue
        }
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

// The app icon, as ic_launcher_foreground.xml: the coffee drop as it is in the app.
func icon(_ size: Double) -> String {
    """
    <defs><clipPath id='drop'><path d='\(dropPath)'/></clipPath></defs>
    <g transform='translate(\(size / 2) \(size / 2 + size * 0.012)) scale(\(size / 132))' stroke-width='3.5' stroke-linecap='round' stroke-linejoin='round'>
      <path d='\(dropPath)' fill='\(cocoa)'/>
      <path d='M-40,-60L40,-60L40,-15L24,-15Q17,-2 9,-12Q2,3 -7,-11Q-15,-3 -24,-15L-40,-15Z' fill='\(cream)' clip-path='url(#drop)'/>
      <path d='\(dropPath)' fill='none' stroke='\(cream)'/>
      <circle cx='-13' cy='14' r='4.5' fill='\(cream)'/><circle cx='13' cy='14' r='4.5' fill='\(cream)'/>
      <path d='M6.93,28.5A8,7 0 0,1 -6.93,28.5' fill='none' stroke='\(cream)'/>
    </g>
    """
}
card("marketing/icon-512.png", 512, 512, background: accent, icon(512))
card("docs/icon.png", 192, 192, background: accent, icon(192))

let lake = "docs/screenshots/companion-note.jpg"
card("marketing/banner-1024x500.png", 1024, 500, shots: [Shot(file: lake, frame: CGRect(x: 520, y: 70, width: 600, height: 400))],
     drop(120, 150, 1.25) + text("Cappuccino", 60, 300, 72, espresso, "start") + text("Draw. Turn. Keep drawing.", 62, 350, 27, cocoa, "start")
        + text("Free · No ads", 62, 392, 21, cocoa, "start"))
card("docs/assets/share.png", 1200, 630, shots: [Shot(file: lake, frame: CGRect(x: 600, y: 95, width: 690, height: 460))],
     drop(140, 190, 1.55) + text("Cappuccino", 66, 380, 86, espresso, "start") + text("Draw. Turn. Keep drawing.", 70, 440, 33, cocoa, "start")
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
     drop(770, 490, 3.9) + "<rect x='110' y='420' width='570' height='190' rx='95' fill='#E3E0D6'/>"
        + (0..<4).map { "<circle cx='\(215 + $0 * 115)' cy='515' r='32' fill='none' stroke='\(cocoa)' stroke-width='10'/>" }.joined()
        + hands + text("Need some quiet?", 540, 980, 78) + text("It hides and peeks until you call it back", 540, 1070, 42, cocoa))
card("marketing/story-new-friend.png", 1080, 1920,
     steam(540, 520, 2.6) + drop(540, 880, 6, happy: true)
        + "<path d='M850,590c-40,-28 -46,-62 -18,-68c12,-2 18,8 18,14c0,-6 6,-16 18,-14c28,6 22,40 -18,68Z' fill='\(accent)'/>"
        + text("Your drawing app", 540, 1370, 80) + text("just got a friend", 540, 1470, 80) + text("Cappuccino · Free · No ads", 540, 1590, 42, cocoa))

// The launch campaign: an ad for an app with no ads, and a roll everyone draws.
let foam = cream, ink = "#2C2C2A"

/// The ink blot, as BLOT in web/companion.js, dripping from under its outline.
func blot(_ x: Double, _ y: Double, _ scale: Double, drips: Bool = true) -> String {
    let dripping = """
    <path d='M-24,30C-22,44 -21,50 -21,57a5.5,5.5 0 0 0 11,0C-10,50 -9,46 -6,38Z' fill='\(ink)'/>
    <path d='M4,38C7,42 8,44 8,47a4,4 0 0 0 8,0C16,44 17,41 20,34Z' fill='\(ink)'/>
    <path d='M12,62C12,62 7.5,69 7.5,72.5a4.5,4.5 0 0 0 9,0C16.500,69 12,62 12,62Z' fill='\(ink)'/>
    <ellipse cx='0' cy='98' rx='34' ry='5.500' fill='\(ink)'/>
    """
    return """
    <g transform='translate(\(x) \(y)) scale(\(scale))'>
      \(drips ? dripping : "")
      <path d='M0,-42C24,-48 36,-28 40,-10C50,8 42,30 22,36C8,48 -18,46 -30,34C-50,30 -54,0 -40,-14C-38,-34 -18,-44 0,-42Z' fill='\(ink)'/>
      <circle cx='46' cy='-34' r='5' fill='\(ink)'/><circle cx='-48' cy='38' r='4' fill='\(ink)'/><circle cx='39' cy='-47' r='4' fill='\(gold)'/>
      <circle cx='-13' cy='2' r='4.5' fill='#F1EFE8'/><circle cx='13' cy='2' r='4.5' fill='#F1EFE8'/>
      <path d='M-6.5,15.750A7.5,7.5 0 0 0 6.5,15.750' fill='none' stroke='#F1EFE8' stroke-width='3.500' stroke-linecap='round'/>
    </g>
    """
}
let about = "Cappuccino · a free drawing app"
card("marketing/campaign-no-ads.png", 1080, 1350, background: foam,
     text("This is an ad", 90, 210, 108, espresso, "start") + text("for an app", 90, 330, 108, espresso, "start") + text("with no ads.", 90, 450, 108, accent, "start")
        + blot(540, 800, 3.7) + text(about, 540, 1280, 38, cocoa))
card("marketing/campaign-no-ads-story.png", 1080, 1920, background: foam,
     text("This is an ad", 90, 400, 108, espresso, "start") + text("for an app", 90, 520, 108, espresso, "start") + text("with no ads.", 90, 640, 108, accent, "start")
        + blot(540, 1060, 4.2) + text(about, 540, 1600, 38, cocoa))
card("marketing/campaign-dice.png", 1080, 1350, background: foam, shots: [Shot(file: "docs/assets/rolls/house-leaning.jpg", frame: CGRect(x: 70, y: 340, width: 940, height: 940), bare: true)],
     text("Blank page?", 540, 200, 108) + text("Roll the dice.", 540, 325, 108, accent) + text(about, 540, 1290, 38, cocoa))
let rolls = [("house-leaning", "The house that leans"), ("person-leap", "The leap"), ("nature-islands", "The islands in the air"), ("city-crystal", "The crystal city")]
for (index, roll) in rolls.enumerated() {
    card("marketing/campaign-roll-\(index + 1).png", 1080, 1350, background: foam, shots: [Shot(file: "docs/assets/rolls/\(roll.0).jpg", frame: CGRect(x: 90, y: 270, width: 900, height: 900), bare: true)],
         text("Roll \(index + 1)", 90, 130, 38, accent, "start") + text(roll.1, 90, 225, 84, espresso, "start")
            + text("Same roll. Your drawing.", 90, 1240, 52, espresso, "start") + text("#CappuccinoRoll", 90, 1300, 36, cocoa, "start") + blot(930, 1225, 0.95, drips: false))
}
