package dev.airdesk.vr;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Connects to VYRA's macOS companion over Wi-Fi (direct IP or Bonjour-discovered host) or USB
 * (127.0.0.1 via adb reverse). Uses a direct Socket HTTP/1.1 client so LAN connections work
 * without loosening the app's cleartext internet policy.
 */
final class MacLink implements AutoCloseable {
    interface Listener { void frame(Bitmap bitmap, String state, boolean control); }
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService frames = Executors.newSingleThreadExecutor();
    private final ExecutorService input = Executors.newSingleThreadExecutor();
    private final AtomicBoolean pending = new AtomicBoolean();
    private final AtomicBoolean moving = new AtomicBoolean();
    private final String prefix;
    private final String explicitHost;
    private final int port;
    private final Listener target;
    private volatile boolean closed;
    private volatile boolean allowed;
    private volatile String discoveredHost;
    private volatile String activeHost;
    private String etag;

    MacLink(String code, Listener target) {
        this(code, null, 8765, target);
    }

    MacLink(String code, String host, int port, Listener target) {
        if (!code.matches("[0-9]{8}")) throw new IllegalArgumentException("Use all eight digits");
        this.prefix = "/" + code + "/";
        this.explicitHost = (host == null || host.isEmpty()) ? null : host;
        this.port = port;
        this.activeHost = this.explicitHost;
        this.target = target;
        frames.execute(this::pump);
    }

    void setDiscoveredHost(String host) {
        if (host != null && !host.isEmpty()) {
            this.discoveredHost = host;
        }
    }

    private static final class HttpReply {
        final int status;
        final String etag;
        final boolean control;
        final byte[] body;

        HttpReply(int status, String etag, boolean control, byte[] body) {
            this.status = status;
            this.etag = etag;
            this.control = control;
            this.body = body;
        }
    }

    private HttpReply execute(String host, String method, String path, String ifNoneMatch, boolean readBody) throws IOException {
        try (Socket socket = new Socket()) {
            socket.setTcpNoDelay(true);
            socket.connect(new InetSocketAddress(host, port), 1200);
            socket.setSoTimeout(2000);
            String hostHeader = host.contains(":") && !host.startsWith("[")
                ? "[" + host + "]:" + port
                : host + ":" + port;
            StringBuilder req = new StringBuilder(160);
            req.append(method).append(' ').append(prefix).append(path).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(hostHeader).append("\r\n");
            req.append("Connection: close\r\n");
            if (ifNoneMatch != null) {
                req.append("If-None-Match: ").append(ifNoneMatch).append("\r\n");
            }
            if ("POST".equals(method)) {
                req.append("Content-Length: 0\r\n");
            }
            req.append("\r\n");
            OutputStream out = socket.getOutputStream();
            out.write(req.toString().getBytes(StandardCharsets.US_ASCII));
            out.flush();

            InputStream in = socket.getInputStream();
            byte[] head = new byte[16384];
            int headLen = 0;
            int sep = -1;
            while (sep < 0) {
                if (headLen == head.length) throw new IOException("Header too large");
                int n = in.read(head, headLen, head.length - headLen);
                if (n < 0) break;
                headLen += n;
                sep = findHeaderEnd(head, headLen);
            }
            if (sep < 0) throw new IOException("Incomplete HTTP response");

            String headerBlock = new String(head, 0, sep, StandardCharsets.US_ASCII);
            String[] lines = headerBlock.split("\r\n");
            if (lines.length == 0) throw new IOException("Empty HTTP response");
            String[] statusParts = lines[0].split(" ", 3);
            if (statusParts.length < 2) throw new IOException("Bad status line");
            int status;
            try {
                status = Integer.parseInt(statusParts[1]);
            } catch (NumberFormatException e) {
                throw new IOException("Invalid HTTP status", e);
            }

            int contentLength = -1;
            String replyEtag = null;
            boolean control = false;
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon <= 0) continue;
                String name = lines[i].substring(0, colon).trim().toLowerCase(Locale.US);
                String value = lines[i].substring(colon + 1).trim();
                if ("content-length".equals(name)) {
                    try { contentLength = Integer.parseInt(value); } catch (NumberFormatException ignored) {}
                } else if ("etag".equals(name)) {
                    replyEtag = value;
                } else if ("x-airdesk-control".equals(name)) {
                    control = "on".equals(value);
                }
            }

            byte[] body = null;
            if (readBody && status == 200) {
                if (contentLength <= 0 || contentLength > 6_000_000) throw new IOException("Invalid length");
                body = new byte[contentLength];
                int bodyOffset = sep + 4;
                int already = Math.min(headLen - bodyOffset, contentLength);
                if (already > 0) System.arraycopy(head, bodyOffset, body, 0, already);
                if (already < contentLength) {
                    new DataInputStream(in).readFully(body, already, contentLength - already);
                }
            }
            return new HttpReply(status, replyEtag, control, body);
        }
    }

    private static int findHeaderEnd(byte[] buf, int len) {
        for (int i = 0; i + 3 < len; i++) {
            if (buf[i] == '\r' && buf[i + 1] == '\n' && buf[i + 2] == '\r' && buf[i + 3] == '\n') {
                return i;
            }
        }
        return -1;
    }

    private void publish(Bitmap image, String message, boolean enabled) {
        allowed = enabled;
        pending.set(true);
        main.post(() -> {
            pending.set(false);
            if (!closed) target.frame(image, message, enabled);
        });
    }

    private HttpReply fetchFrame() throws IOException {
        if (explicitHost != null) {
            return execute(explicitHost, "GET", "frame.jpg", etag, true);
        }
        String current = activeHost;
        if (current != null) {
            return execute(current, "GET", "frame.jpg", etag, true);
        }
        String disc = discoveredHost;
        if (disc != null) {
            try {
                HttpReply r = execute(disc, "GET", "frame.jpg", etag, true);
                activeHost = disc;
                return r;
            } catch (IOException ignored) {}
        }
        try {
            HttpReply r = execute("127.0.0.1", "GET", "frame.jpg", etag, true);
            activeHost = "127.0.0.1";
            return r;
        } catch (IOException e) {
            String retryDisc = discoveredHost;
            if (retryDisc != null && !retryDisc.equals(disc)) {
                HttpReply r = execute(retryDisc, "GET", "frame.jpg", etag, true);
                activeHost = retryDisc;
                return r;
            }
            throw e;
        }
    }

    private void pump() {
        boolean lastControl = false;
        while (!closed) {
            long start = SystemClock.elapsedRealtime();
            int interval = 50;
            try {
                if (!pending.get()) {
                    HttpReply reply = fetchFrame();
                    int status = reply.status;
                    boolean control = reply.control;
                    if (status == 200) {
                        byte[] bytes = reply.body;
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                        if (o.outWidth < 1 || o.outHeight < 1 || o.outWidth > 2048 || o.outHeight > 2048)
                            throw new IOException();
                        o.inJustDecodeBounds = false;
                        Bitmap image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);
                        if (image == null) throw new IOException();
                        etag = reply.etag;
                        lastControl = control;
                        publish(image, control ? "Control on" : "View only", control);
                    } else if (status == 304) {
                        if (control != lastControl) etag = null;
                    } else if (status == 404) {
                        publish(null, "Check the pairing code", false);
                        return;
                    } else if (status == 429) {
                        etag = null;
                        publish(null, "Too many wrong attempts; waiting", false);
                        interval = 2500;
                    } else {
                        etag = null;
                        publish(null, "Waiting for sharing", false);
                        interval = 750;
                    }
                }
            } catch (IOException e) {
                etag = null;
                if (explicitHost == null) activeHost = null;
                publish(null, explicitHost != null
                    ? "Start sharing on Mac (" + explicitHost + ")"
                    : "Start sharing on Mac over Wi-Fi", false);
                interval = 1200;
            }
            try {
                Thread.sleep(Math.max(1, interval - (SystemClock.elapsedRealtime() - start)));
            } catch (InterruptedException e) { return; }
        }
    }

    // Move requests may be dropped under load. Preserve the order of press and release.
    void event(String type, float x, float y, int wheel) {
        if (closed || !allowed) return;
        String host = explicitHost != null ? explicitHost : activeHost;
        if (host == null) return;
        boolean move = type.equals("move") || type.equals("scroll");
        if (move && !moving.compareAndSet(false, true)) return;
        input.execute(() -> {
            try {
                if (closed && !type.equals("up")) return;
                String q = "input?type=" + type + "&x=" + Math.min(1, Math.max(0, x))
                    + "&y=" + Math.min(1, Math.max(0, y)) + (type.equals("scroll") ? "&dy=" + wheel : "");
                execute(host, "POST", q, null, false);
            } catch (IOException ignored) { /* the frame channel reports disconnects */ }
            finally {
                if (move) moving.set(false);
            }
        });
    }

    public void close() {
        closed = true;
        frames.shutdownNow();
        input.shutdown();
    }
}
