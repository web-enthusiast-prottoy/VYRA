package dev.airdesk.vr;

import android.view.Surface;

// Deliberately no display ID, package, shell command or arbitrary key input.
interface IAppDisplay {
    int open(in Surface target) = 1;
    oneway void pointer(int action, float u, float v, long time) = 2;
    oneway void back() = 3;
    void close() = 4;
    void destroy() = 16777114;
}
