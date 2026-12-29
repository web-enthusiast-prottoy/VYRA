import ApplicationServices
import Foundation

struct Input {
    enum Action: String {
        case click, down, move, up, scroll, key
    }

    let action: Action
    let point: CGPoint?
    let wheel: Int32
    let keyCode: CGKeyCode

    private static let keys: [String: CGKeyCode] = [
        "Enter": 36, "Backspace": 51, "Escape": 53, "Tab": 48, "Space": 49,
        "ArrowLeft": 123, "ArrowRight": 124, "ArrowDown": 125, "ArrowUp": 126
    ]

    init?(query: String) {
        var arguments = [String: String]()
        for field in query.split(separator: "&", omittingEmptySubsequences: false) {
            let pair = field.split(separator: "=", maxSplits: 1)
            guard pair.count == 2, let key = String(pair[0]).removingPercentEncoding,
                  let value = String(pair[1]).removingPercentEncoding, arguments[key] == nil else {
                return nil
            }
            arguments[key] = value
        }
        guard let name = arguments.removeValue(forKey: "type"), let action = Action(rawValue: name) else {
            return nil
        }
        self.action = action
        if let x = arguments.removeValue(forKey: "x"), let y = arguments.removeValue(forKey: "y") {
            guard let horizontal = Double(x), let vertical = Double(y),
                  (0...1).contains(horizontal), (0...1).contains(vertical), action != .key else {
                return nil
            }
            point = CGPoint(x: horizontal, y: vertical)
        } else {
            guard action == .scroll || action == .key else { return nil }
            point = nil
        }
        if action == .scroll {
            guard let value = arguments.removeValue(forKey: "dy"), let delta = Int32(value),
                  (-1200...1200).contains(delta) else { return nil }
            wheel = delta
        } else {
            wheel = 0
        }
        if action == .key {
            guard let name = arguments.removeValue(forKey: "key"), let code = Self.keys[name] else {
                return nil
            }
            keyCode = code
        } else {
            keyCode = 0
        }
        guard arguments.isEmpty else { return nil }
    }
}

// Called exclusively on the server queue. A lost connection must never leave the button held.
final class Pointer {
    private let display: CGDirectDisplayID
    private var pressedAt: CGPoint?
    private let timeout: DispatchSourceTimer

    init(display: CGDirectDisplayID, queue: DispatchQueue) {
        self.display = display
        timeout = DispatchSource.makeTimerSource(queue: queue)
        timeout.setEventHandler { [weak self] in self?.release() }
        timeout.activate()
    }

    private func post(_ type: CGEventType, at point: CGPoint) {
        let event = CGEvent(mouseEventSource: nil, mouseType: type, mouseCursorPosition: point, mouseButton: .left)
        event?.post(tap: .cghidEventTap)
    }

    func release() {
        if let point = pressedAt {
            post(.leftMouseUp, at: point)
            pressedAt = nil
        }
        timeout.schedule(deadline: .distantFuture)
    }

    func perform(_ input: Input) -> Bool {
        let bounds = CGDisplayBounds(display)
        guard !bounds.isEmpty else { return false }
        let point = input.point.map {
            CGPoint(x: bounds.minX + $0.x * (bounds.width - 1),
                    y: bounds.minY + $0.y * (bounds.height - 1))
        }
        switch input.action {
        case .click:
            guard let point, pressedAt == nil else { return false }
            post(.leftMouseDown, at: point)
            post(.leftMouseUp, at: point)
        case .down:
            guard let point, pressedAt == nil else { return false }
            post(.leftMouseDown, at: point)
            pressedAt = point
        case .move:
            guard let point else { return false }
            if pressedAt != nil {
                post(.leftMouseDragged, at: point)
                pressedAt = point
            } else {
                post(.mouseMoved, at: point)
            }
        case .up:
            guard let point, pressedAt != nil else { return false }
            pressedAt = point
            release()
        case .scroll:
            guard pressedAt == nil else { return false }
            if let point { post(.mouseMoved, at: point) }
            let event = CGEvent(scrollWheelEvent2Source: nil, units: .pixel, wheelCount: 1,
                                wheel1: -input.wheel, wheel2: 0, wheel3: 0)
            event?.post(tap: .cghidEventTap)
        case .key:
            guard pressedAt == nil else { return false }
            for down in [true, false] {
                CGEvent(keyboardEventSource: nil, virtualKey: input.keyCode, keyDown: down)?.post(tap: .cghidEventTap)
            }
        }
        if pressedAt != nil { timeout.schedule(deadline: .now() + 2) }
        return true
    }
}
