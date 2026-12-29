package dev.airdesk.vr;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** ADB reverse only. Neither the endpoint nor the session code goes into preferences. */
final class MacLink implements AutoCloseable {
    interface Listener { void frame(Bitmap bitmap, String state, boolean control); }
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService frames = Executors.newSingleThreadExecutor();
    private final ExecutorService input = Executors.newSingleThreadExecutor();
    private final AtomicBoolean pending = new AtomicBoolean();
    private final AtomicBoolean moving = new AtomicBoolean();
    private final String base;
    private final Listener target;
    private volatile boolean closed;
    private volatile boolean allowed;
    private String etag;

    MacLink(String code, Listener target) {
        if (!code.matches("[0-9]{8}")) throw new IllegalArgumentException("Use all eight digits");
        this.target = target;
        base = "http://127.0.0.1:8765/" + code + "/";
        frames.execute(this::pump);
    }

    private HttpURLConnection request(String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection)new URL(base + path).openConnection(Proxy.NO_PROXY);
        c.setConnectTimeout(900);
        c.setReadTimeout(1500);
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        return c;
    }

    private void publish(Bitmap image, String message, boolean enabled) {
        allowed = enabled;
        pending.set(true);
        main.post(() -> {
            pending.set(false);
            if (!closed) target.frame(image, message, enabled);
        });
    }

    private void pump() {
        boolean lastControl = false;
        while (!closed) {
            long start = SystemClock.elapsedRealtime();
            int interval = 50;
            HttpURLConnection c = null;
            try {
                if (!pending.get()) {
                    c = request("frame.jpg");
                    if (etag != null) c.setRequestProperty("If-None-Match",etag);
                    int status = c.getResponseCode();
                    boolean control = "on".equals(c.getHeaderField("X-AirDesk-Control"));
                    if (status == 200) {
                        int len = c.getContentLength();
                        if (len <= 0 || len > 6_000_000) throw new IOException();
                        byte[] bytes = new byte[len];
                        try (DataInputStream stream = new DataInputStream(c.getInputStream())) {
                            stream.readFully(bytes);
                        }
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inJustDecodeBounds = true;
                        BitmapFactory.decodeByteArray(bytes,0,len,o);
                        if (o.outWidth<1 || o.outHeight<1 || o.outWidth>2048 || o.outHeight>2048)
                            throw new IOException();
                        o.inJustDecodeBounds=false;
                        Bitmap image = BitmapFactory.decodeByteArray(bytes,0,len,o);
                        if (image==null) throw new IOException();
                        etag=c.getHeaderField("ETag");
                        lastControl=control;
                        publish(image, control ? "Control on" : "View only", control);
                    } else if (status == 304) {
                        if (control != lastControl) etag=null;
                    } else if (status == 404) {
                        publish(null,"Check the pairing code",false);
                        return;
                    } else {
                        etag=null;
                        publish(null,"Waiting for sharing",false);
                        interval=750;
                    }
                }
            } catch (IOException e) {
                etag=null;
                publish(null,"Check USB and start sharing",false);
                interval=1200;
            } finally { if (c!=null) c.disconnect(); }
            try {
                Thread.sleep(Math.max(1, interval-(SystemClock.elapsedRealtime()-start)));
            } catch (InterruptedException e) { return; }
        }
    }

    // Move requests may be dropped under load. Preserve the order of press and release.
    void event(String type, float x, float y, int wheel) {
        if (closed || !allowed) return;
        boolean move=type.equals("move") || type.equals("scroll");
        if (move && !moving.compareAndSet(false,true)) return;
        input.execute(() -> {
            HttpURLConnection c=null;
            try {
                if (closed && !type.equals("up")) return;
                String q="input?type="+type+"&x="+Math.min(1,Math.max(0,x))
                    +"&y="+Math.min(1,Math.max(0,y))+(type.equals("scroll")?"&dy="+wheel:"");
                c=request(q);
                c.setRequestMethod("POST");
                c.setFixedLengthStreamingMode(0);
                c.setDoOutput(true);
                c.getOutputStream().close();
                c.getResponseCode();
            } catch (IOException ignored) { /* the frame channel reports disconnects */ }
            finally {
                if (move) moving.set(false);
                if (c!=null) c.disconnect();
            }
        });
    }

    public void close() {
        closed=true;
        frames.shutdownNow();
        input.shutdown();
    }
}
