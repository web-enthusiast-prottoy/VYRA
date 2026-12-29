import AppKit
import ScreenCaptureKit

@main
@MainActor
final class App: NSObject, NSApplicationDelegate, NSWindowDelegate {
    private let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 480, height: 506),
                                  styleMask: [.titled, .closable, .miniaturizable, .fullSizeContentView], backing: .buffered, defer: false)
    private let displays = NSPopUpButton()
    private let status = NSTextField(labelWithString: "")
    private let code = NSTextField(labelWithString: "")
    private let message = NSTextField(wrappingLabelWithString: "")
    private let control = NSSwitch()
    private let buttonPlate = NSView()
    private let share = NSButton()
    private var screens = [NSScreen]()
    private var session: UUID?
    private var server: Server?
    private var capture: Capture?
    private let accent = NSColor(srgbRed: 0.75, green: 0.80, blue: 1, alpha: 1)

    static func main() {
        let app = NSApplication.shared
        let delegate = App()
        app.delegate = delegate
        app.setActivationPolicy(.regular)
        app.run()
    }

    func applicationDidFinishLaunching(_ notification: Notification) {
        let menu = NSMenu()
        let appItem = NSMenuItem()
        appItem.submenu = NSMenu()
        appItem.submenu?.addItem(withTitle: "Quit VYRA", action: #selector(NSApplication.terminate(_:)),
                                  keyEquivalent: "q")
        menu.addItem(appItem)
        NSApp.mainMenu = menu
        window.delegate = self
        window.title = "VYRA"
        window.titlebarAppearsTransparent = true
        window.titleVisibility = .hidden
        window.isMovableByWindowBackground = true
        window.appearance = NSAppearance(named: .darkAqua)
        window.backgroundColor = NSColor(srgbRed: 0.075, green: 0.094, blue: 0.13, alpha: 1)
        window.isReleasedWhenClosed = false
        layout()
        refreshDisplays()
        stop("Connect your phone over USB, then start sharing.")
        NotificationCenter.default.addObserver(self, selector: #selector(displaysChanged),
                                               name: NSApplication.didChangeScreenParametersNotification, object: nil)
        window.center()
        window.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
    }

    private func layout() {
        guard let content = window.contentView else { return }
        func place(_ view: NSView, _ x: CGFloat, _ y: CGFloat, _ width: CGFloat, _ height: CGFloat) {
            view.frame = NSRect(x: x, y: y, width: width, height: height)
            content.addSubview(view)
        }
        func label(_ text: String, _ size: CGFloat, weight: NSFont.Weight = .medium) -> NSTextField {
            let field = NSTextField(labelWithString: text)
            field.font = NSFont.systemFont(ofSize: size, weight: weight)
            return field
        }
        func glass(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, radius: CGFloat = 23) {
            let plate = NSVisualEffectView()
            plate.material = .hudWindow
            plate.state = .active
            plate.blendingMode = .withinWindow
            plate.wantsLayer = true
            plate.layer?.cornerRadius = radius
            plate.layer?.cornerCurve = .continuous
            plate.layer?.masksToBounds = true
            plate.layer?.borderWidth = 1
            plate.layer?.borderColor = NSColor(white: 1, alpha: 0.24).cgColor
            place(plate, x, y, w, h)
        }
        func symbol(_ name: String, y: CGFloat) {
            let icon = NSImageView()
            icon.image = NSImage(systemSymbolName: name, accessibilityDescription: nil)
            icon.symbolConfiguration = .init(pointSize: 16, weight: .medium)
            icon.contentTintColor = accent
            place(icon, 45, y, 24, 24)
        }
        content.wantsLayer = true
        if let wallpaper = Bundle.main.image(forResource: "dusk") {
            let background = CALayer()
            background.frame = content.bounds
            background.contents = wallpaper.cgImage(forProposedRect: nil, context: nil, hints: nil)
            background.contentsGravity = .resizeAspectFill
            background.masksToBounds = true
            content.layer?.addSublayer(background)
            let tint = CAGradientLayer()
            tint.frame = content.bounds
            tint.colors = [0.50, 0.12, 0.62].map {
                NSColor(srgbRed: 0.04, green: 0.05, blue: 0.16, alpha: $0).cgColor
            }
            content.layer?.addSublayer(tint)
        }
        let icon = NSImageView()
        icon.image = Bundle.main.image(forResource: "prism")
        icon.imageScaling = .scaleProportionallyUpOrDown
        place(icon, 28, 398, 62, 62)
        place(label("VYRA", 28, weight: .bold), 102, 426, 200, 35)
        place(label("Mac display sharing", 14), 103, 404, 210, 21)
        glass(343, 413, 109, 34, radius: 17)
        status.alignment = .center
        status.font = NSFont.systemFont(ofSize: 13, weight: .semibold)
        place(status, 346, 420, 103, 20)

        glass(26, 263, 428, 115)
        symbol("display", y: 337)
        place(label("Display", 15), 78, 338, 85, 22)
        displays.setAccessibilityLabel("Shared display")
        place(displays, 160, 333, 278, 30)
        let line = NSBox()
        line.boxType = .separator
        place(line, 46, 320, 388, 1)
        symbol("cursorarrow", y: 280)
        place(label("Allow remote control", 15), 78, 281, 290, 22)
        control.target = self
        control.action = #selector(toggleControl)
        control.setAccessibilityLabel("Allow remote control")
        place(control, 388, 277, 46, 30)

        glass(26, 129, 428, 119)
        let title = label("Pairing code", 14)
        title.alignment = .center
        place(title, 28, 206, 424, 22)
        code.alignment = .center
        code.font = NSFont.monospacedDigitSystemFont(ofSize: 38, weight: .semibold)
        code.setAccessibilityLabel("Pairing code")
        place(code, 28, 151, 424, 49)

        buttonPlate.wantsLayer = true
        buttonPlate.layer?.cornerRadius = 18
        buttonPlate.layer?.borderColor = NSColor(white: 1, alpha: 0.3).cgColor
        buttonPlate.layer?.borderWidth = 1
        place(buttonPlate, 26, 73, 428, 36)
        share.bezelStyle = .rounded
        share.controlSize = .large
        share.font = NSFont.systemFont(ofSize: 15, weight: .semibold)
        share.target = self
        share.action = #selector(toggleSharing)
        place(share, 22, 68, 436, 44)
        message.font = NSFont.systemFont(ofSize: 13, weight: .medium)
        message.alignment = .center
        message.textColor = .white
        place(message, 26, 12, 428, 42)
    }

    private func refreshDisplays() {
        screens = NSScreen.screens
        displays.removeAllItems()
        for (index, screen) in screens.enumerated() {
            displays.addItem(withTitle: "\(index + 1)   \(screen.localizedName)")
        }
    }

    @objc private func displaysChanged() {
        if session != nil { stop("The display layout changed. Start sharing again.") }
        refreshDisplays()
        share.isEnabled = !screens.isEmpty
    }

    @objc private func toggleSharing() {
        if session != nil {
            stop("Sharing stopped. Start again to get a new pairing code.")
            return
        }
        guard screens.indices.contains(displays.indexOfSelectedItem) else { return }
        guard CGPreflightScreenCaptureAccess() || CGRequestScreenCaptureAccess() else {
            message.stringValue = "Allow screen recording in System Settings, then reopen VYRA."
            return
        }
        let screen = screens[displays.indexOfSelectedItem]
        guard let number = screen.deviceDescription[NSDeviceDescriptionKey("NSScreenNumber")] as? NSNumber,
              let viewerPath = Bundle.main.url(forResource: "viewer", withExtension: "html"),
              let viewer = try? Data(contentsOf: viewerPath) else {
            message.stringValue = "Could not load the display or the bundled viewer."
            return
        }
        let id = UUID()
        session = id
        displays.isEnabled = false
        status.stringValue = "Starting…"
        share.title = "Stop sharing"
        buttonPlate.layer?.backgroundColor = NSColor.systemRed.cgColor
        share.bezelColor = .systemRed
        message.stringValue = "Preparing the selected display."
        let pairing = String(format: "%08d", Int.random(in: 0..<100_000_000))
        Task {
            do {
                let content = try await SCShareableContent.excludingDesktopWindows(false, onScreenWindowsOnly: true)
                guard session == id else { return }
                guard let display = content.displays.first(where: { $0.displayID == number.uint32Value }) else {
                    stop("The selected display is unavailable.")
                    return
                }
                let scale = min(screen.backingScaleFactor, 1440 / max(screen.frame.width, screen.frame.height))
                let size = CGSize(width: (screen.frame.width * scale).rounded(),
                                  height: (screen.frame.height * scale).rounded())
                let server = try Server(code: pairing, viewer: viewer, display: display.displayID, size: size) { [weak self] in
                    DispatchQueue.main.async {
                        guard let self, self.session == id else { return }
                        self.control.state = .off
                        self.message.stringValue = "Accessibility permission ended. Enable control again to resume."
                    }
                }
                self.server = server
                let apps = content.applications.filter { $0.processID == ProcessInfo.processInfo.processIdentifier }
                let capture = try Capture(display: display, excluding: apps, server: server, size: size) { [weak self] in
                    DispatchQueue.main.async {
                        if self?.session == id { self?.stop("Screen capture ended. Start sharing again.") }
                    }
                }
                self.capture = capture
                try await capture.start()
                guard session == id else {
                    capture.stop()
                    return
                }
                server.start(onReady: { [weak self] in
                    DispatchQueue.main.async { [weak self] in
                        guard let self, session == id else { return }
                        status.stringValue = "Sharing"
                        status.textColor = accent
                        code.stringValue = pairing
                        code.textColor = accent
                        control.isEnabled = true
                        message.stringValue = "Enter this code on your phone. Keep it private."
                    }
                }, onError: { [weak self] error in
                    DispatchQueue.main.async {
                        if self?.session == id { self?.stop("Could not open port 8765. \(error.localizedDescription)") }
                    }
                })
            } catch {
                if session == id { stop("Could not start sharing. Check screen recording permission and try again.") }
            }
        }
    }

    @objc private func toggleControl() {
        if control.state == .on {
            let options = [kAXTrustedCheckOptionPrompt.takeUnretainedValue() as String: true] as CFDictionary
            guard AXIsProcessTrustedWithOptions(options) else {
                control.state = .off
                message.stringValue = "Allow VYRA in Accessibility settings, then enable control again."
                return
            }
        }
        server?.setInputEnabled(control.state == .on)
        message.stringValue = control.state == .on
            ? "Your phone can control the mouse and send navigation keys."
            : "Remote control is off. Your phone can still view the display."
    }

    private func stop(_ reason: String) {
        session = nil
        server?.stop()
        capture?.stop()
        server = nil
        capture = nil
        displays.isEnabled = true
        control.state = .off
        control.isEnabled = false
        status.stringValue = "Idle"
        status.textColor = .white
        code.stringValue = "••••••••"
        code.textColor = NSColor(white: 1, alpha: 0.52)
        share.title = "Start sharing"
        let purple = NSColor(srgbRed: 0.33, green: 0.31, blue: 0.81, alpha: 1)
        buttonPlate.layer?.backgroundColor = purple.cgColor
        share.bezelColor = purple
        share.isEnabled = !screens.isEmpty
        message.stringValue = reason
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { true }

    func applicationWillTerminate(_ notification: Notification) {
        stop("")
    }
}
