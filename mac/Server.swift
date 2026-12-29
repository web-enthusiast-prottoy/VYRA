import ApplicationServices
import Foundation
import Network

private struct Request {
    let method: String
    let target: String
    var headers = [String: String]()

    init?(_ data: Data, port: UInt16) {
        guard let text = String(data: data, encoding: .utf8) else { return nil }
        var lines = text.components(separatedBy: "\r\n")
        let request = lines.removeFirst().components(separatedBy: " ")
        guard request.count == 3, request[2] == "HTTP/1.1" || request[2] == "HTTP/1.0" else { return nil }
        method = request[0]
        target = request[1]
        for line in lines {
            guard let colon = line.firstIndex(of: ":") else { return nil }
            let name = line[..<colon].lowercased()
            guard headers[name] == nil else { return nil }
            headers[name] = line[line.index(after: colon)...].trimmingCharacters(in: .whitespaces)
        }
        guard let host = headers["host"], ["127.0.0.1:\(port)", "localhost:\(port)"].contains(host),
              headers["transfer-encoding"] == nil, (headers["content-length"] ?? "0") == "0",
              headers["origin"] == nil || headers["origin"] == "http://\(host)",
              headers["sec-fetch-site"] != "cross-site" else { return nil }
    }
}

private struct Response {
    let status: String
    var contentType = "text/plain"
    var body = Data()
    var headers = [String]()

    func send(to connection: NWConnection, finish: @escaping () -> Void) {
        let lines = [
            "HTTP/1.1 \(status)", "Connection: close", "Content-Type: \(contentType)",
            "Content-Length: \(body.count)", "Cache-Control: no-store", "Referrer-Policy: no-referrer",
            "X-Content-Type-Options: nosniff", "X-Frame-Options: DENY"
        ] + headers
        var data = Data((lines.joined(separator: "\r\n") + "\r\n\r\n").utf8)
        data.append(body)
        connection.send(content: data, completion: .contentProcessed { _ in finish() })
    }
}

final class Server {
    static let port: UInt16 = 8765
    private let queue = DispatchQueue(label: "AirDesk.loopback", qos: .userInitiated)
    private let listener: NWListener
    private let prefix: String
    private let viewer: Data
    private let size: CGSize
    private let pointer: Pointer
    private let onRevoked: () -> Void
    private var connections = [ObjectIdentifier: NWConnection]()
    private var image: Data?
    private var sequence = 0
    private var inputEnabled = false
    private var stopped = false

    init(code: String, viewer: Data, display: CGDirectDisplayID, size: CGSize, onRevoked: @escaping () -> Void = {}) throws {
        self.prefix = "/\(code)/"
        self.viewer = viewer
        self.size = size
        self.onRevoked = onRevoked
        pointer = Pointer(display: display, queue: queue)
        let parameters = NWParameters.tcp
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: NWEndpoint.Port(rawValue: Self.port)!)
        parameters.allowLocalEndpointReuse = true
        listener = try NWListener(using: parameters)
    }

    func start(onReady: @escaping () -> Void, onError: @escaping (NWError) -> Void) {
        listener.stateUpdateHandler = { state in
            switch state {
            case .ready: onReady()
            case .failed(let error), .waiting(let error): onError(error)
            default: break
            }
        }
        listener.newConnectionHandler = { [weak self] connection in
            guard let self, !stopped, connections.count < 16 else {
                connection.cancel()
                return
            }
            let id = ObjectIdentifier(connection)
            connections[id] = connection
            connection.start(queue: queue)
            queue.asyncAfter(deadline: .now() + 5) { [weak self, weak connection] in
                if let connection { self?.finish(connection) }
            }
            receive(connection, data: Data())
        }
        listener.start(queue: queue)
    }

    func publish(_ data: Data) {
        queue.async {
            guard !self.stopped else { return }
            self.image = data
            self.sequence += 1
        }
    }

    func setInputEnabled(_ enabled: Bool) {
        queue.sync {
            inputEnabled = enabled && !stopped
            if !inputEnabled { pointer.release() }
        }
    }

    func stop() {
        queue.sync {
            stopped = true
            pointer.release()
            listener.cancel()
            for connection in connections.values { connection.cancel() }
            connections.removeAll()
            image = nil
        }
    }

    private func finish(_ connection: NWConnection) {
        connections.removeValue(forKey: ObjectIdentifier(connection))?.cancel()
    }

    private func receive(_ connection: NWConnection, data: Data) {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 8192) { [weak self] bytes, _, complete, error in
            guard let self, connections[ObjectIdentifier(connection)] != nil else { return }
            var buffer = data
            if let bytes { buffer.append(bytes) }
            if error == nil, buffer.count <= 8192 {
                if let end = buffer.range(of: Data("\r\n\r\n".utf8)) {
                    if end.upperBound == buffer.endIndex,
                       let request = Request(buffer[..<end.lowerBound], port: Self.port) {
                        respond(to: request).send(to: connection) { self.finish(connection) }
                        return
                    }
                } else if !complete {
                    receive(connection, data: buffer)
                    return
                }
            }
            Response(status: "400 Bad Request").send(to: connection) { self.finish(connection) }
        }
    }

    private func respond(to request: Request) -> Response {
        let missing = Response(status: "404 Not Found")
        guard request.target.hasPrefix(prefix) else { return missing }
        let path = request.target.dropFirst(prefix.count)
        if inputEnabled && !AXIsProcessTrusted() {
            inputEnabled = false
            pointer.release()
            onRevoked()
        }
        let control = "X-AirDesk-Control: \(inputEnabled ? "on" : "off")"
        if request.method == "GET" {
            switch path {
            case "":
                return Response(status: "200 OK", contentType: "text/html; charset=utf-8", body: viewer)
            case "prism.png", "dusk.jpg":
                guard let file = Bundle.main.resourceURL?.appendingPathComponent(String(path)),
                      let data = try? Data(contentsOf: file) else { return missing }
                return Response(status: "200 OK", contentType: path == "prism.png" ? "image/png" : "image/jpeg",
                                body: data)
            case "status":
                let status = """
                {"ready":\(image != nil),"input":\(inputEnabled),"width":\(Int(size.width)),"height":\(Int(size.height))}
                """
                return Response(status: "200 OK", contentType: "application/json", body: Data(status.utf8))
            case "frame.jpg":
                guard let image else {
                    return Response(status: "503 Service Unavailable", headers: [control])
                }
                let tag = "\"\(sequence)\""
                let headers = [control, "ETag: \(tag)"]
                if request.headers["if-none-match"] == tag {
                    return Response(status: "304 Not Modified", headers: headers)
                }
                return Response(status: "200 OK", contentType: "image/jpeg", body: image, headers: headers)
            default: return missing
            }
        }
        guard request.method == "POST", path.hasPrefix("input?") else { return missing }
        guard inputEnabled else { return Response(status: "403 Forbidden") }
        guard let input = Input(query: String(path.dropFirst("input?".count))) else {
            return Response(status: "400 Bad Request")
        }
        return pointer.perform(input) ? Response(status: "204 No Content") : Response(status: "409 Conflict")
    }
}
