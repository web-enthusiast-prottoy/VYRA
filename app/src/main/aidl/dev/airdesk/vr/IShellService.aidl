package dev.airdesk.vr;

import android.os.ParcelFileDescriptor;
import android.view.Surface;

interface IShellService {
    void destroy() = 16777114;

    int createDisplay(String name, int width, int height, int dpi, in Surface surface) = 1;
    void resizeDisplay(int displayId, int width, int height, int dpi) = 2;
    void setSurface(int displayId, in Surface surface) = 3;
    void releaseDisplay(int displayId) = 4;

    /** null on success, otherwise an error message. */
    String launch(int displayId, String component) = 5;
    /** 1: an app is on the display, 0: empty, -1: unknown. */
    int hasContent(int displayId) = 6;

    oneway void touch(int displayId, int action, float x, float y, long downTime) = 7;
    oneway void scroll(int displayId, float x, float y, float h, float v) = 8;
    oneway void key(int displayId, int action, int keyCode, int metaState) = 9;
    oneway void text(int displayId, String text) = 10;

    /** Installs an APK stream as shell UID 2000; returns null on success or an error message. */
    String installApk(in ParcelFileDescriptor apk, long sizeBytes) = 11;
}
