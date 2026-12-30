package dev.airdesk.vr;

import android.annotation.SuppressLint;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

/** Accepts an IShellService binder from an app_process UID 2000 shell helper during user-initiated wireless debugging setup. */
public final class DisplayBridge extends ContentProvider {
    private static final class Main {
        static final Handler handler = new Handler(Looper.getMainLooper());
    }

    public interface Listener {
        String getSessionId();
        void onDisplayServiceReady(IShellService service);
        void onDisplayServiceFailed(String reason);
    }

    private static volatile Listener activeListener;
    private static final Runnable timeout = () -> {
        Listener l = activeListener;
        activeListener = null;
        if (l != null) l.onDisplayServiceFailed("Connection timed out · check Wireless debugging");
    };

    public static void expect(Listener listener) {
        Main.handler.removeCallbacks(timeout);
        activeListener = listener;
        Main.handler.postDelayed(timeout, 16000);
    }

    public static void cancel(Listener listener) {
        if (activeListener == listener) {
            activeListener = null;
            Main.handler.removeCallbacks(timeout);
        }
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (Binder.getCallingUid() != 2000 || !"attach".equals(method) || extras == null) {
            throw new SecurityException("Shell display helper required");
        }
        IBinder binder = extras.getBinder("display");
        if (binder == null) throw new IllegalArgumentException("Missing display service");
        Bundle reply = new Bundle();
        reply.putBinder("client", Client.token);
        Main.handler.post(() -> {
            Listener l = activeListener;
            IShellService svc = IShellService.Stub.asInterface(binder);
            // A cancelled discovery can finish after a retry has already started.
            if (l != null && svc != null && l.getSessionId().equals(extras.getString("session"))) {
                cancel(l);
                l.onDisplayServiceReady(svc);
            } else if (svc != null) {
                try { svc.destroy(); } catch (Exception ignored) {}
            }
        });
        return reply;
    }

    private static final class Client {
        static final Binder token = new Binder();
    }

    /** Entry point for app_process started by PhoneAdb (uid 2000). */
    public static void main(String[] args) {
        if (android.os.Process.myUid() != 2000 || args.length != 2 ||
            (!args[0].equals("dev.airdesk.vr") && !args[0].equals("dev.airdesk.vr.lab"))) {
            return;
        }
        try {
            Looper.prepareMainLooper();
            Class<?> type = Class.forName("android.app.ActivityThread");
            Object thread = type.getMethod("systemMain").invoke(null);
            Context system = (Context) type.getMethod("getSystemContext").invoke(thread);
            Context app = system.createPackageContext(args[0], 0);
            ShellService service = new ShellService(app);
            Bundle request = new Bundle();
            request.putBinder("display", service);
            request.putString("session", args[1]);
            Bundle reply = attach(args[0] + ".display", request);
            if (reply == null) return;
            IBinder token = reply.getBinder("client");
            if (token == null) return;
            token.linkToDeath(() -> {
                try { service.destroy(); } catch (Exception ignored) { System.exit(0); }
            }, 0);
            Looper.loop();
        } catch (Exception failure) {
            Log.e("VyraDisplay", "Display helper failed", failure);
        } finally {
            System.exit(0);
        }
    }

    @SuppressLint({"PrivateApi", "DiscouragedPrivateApi"})
    private static Bundle attach(String authority, Bundle request) throws Exception {
        Object manager = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        Class<?> api = Class.forName("android.app.IActivityManager");
        Binder token = new Binder();
        Object holder = api.getMethod("getContentProviderExternal", String.class, int.class, IBinder.class, String.class)
            .invoke(manager, authority, 0, token, "VYRA");
        if (holder == null) return null;
        try {
            Object provider = holder.getClass().getField("provider").get(holder);
            Class<?> type = Class.forName("android.content.IContentProvider");
            if (Build.VERSION.SDK_INT >= 31) {
                android.content.AttributionSource source = new android.content.AttributionSource.Builder(2000)
                    .setPackageName("com.android.shell").build();
                return (Bundle) type.getMethod("call", android.content.AttributionSource.class, String.class,
                    String.class, String.class, Bundle.class).invoke(provider, source, authority, "attach", null, request);
            }
            return (Bundle) type.getMethod("call", String.class, String.class, String.class, String.class,
                String.class, Bundle.class).invoke(provider, "com.android.shell", null, authority, "attach", null, request);
        } finally {
            api.getMethod("removeContentProviderExternal", String.class, IBinder.class).invoke(manager, authority, token);
        }
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Cursor query(Uri uri, String[] fields, String where, String[] args, String order) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String where, String[] args) { throw new UnsupportedOperationException(); }
}
