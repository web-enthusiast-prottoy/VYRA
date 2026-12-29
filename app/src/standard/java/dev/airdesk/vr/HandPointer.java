package dev.airdesk.vr;

/** One hand, one capture at a time. Coordinates are normalized to the upright camera image. */
final class HandPointer {
    private static final long MS = 1_000_000L;
    private static final float CONTACT = 0.30f;
    private static final float OPEN = 0.46f;

    float x, y, gap;
    boolean down;
    private long last = -1;
    private long opened = -1, closing = -1, releasing = -1;
    private boolean armed;
    private float palmX, palmY, scale;
    private float anchorX, anchorY, anchorPalmX, anchorPalmY;

    void reset() {
        last = opened = closing = releasing = -1;
        armed = down = false;
    }

    // MediaPipe expresses z in units of image width, including after rotation.
    private static float distance(float[] xy, float[] z, int a, int b, float aspect) {
        float dx = xy[2 * a] - xy[2 * b];
        float dy = (xy[2 * a + 1] - xy[2 * b + 1]) * aspect;
        float dz = z[a] - z[b];
        return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static boolean inside(float[] xy, int joint, float margin) {
        float u = xy[2 * joint], v = xy[2 * joint + 1];
        return u >= margin && u <= 1 - margin && v >= margin && v <= 1 - margin;
    }

    boolean update(float[] xy, float[] z, float aspect, long time) {
        for (int i = 0; i < 21; i++) {
            if (!inside(xy, i, -0.10f) || !Float.isFinite(z[i])) {
                reset();
                return false;
            }
        }
        float length = distance(xy, z, 0, 9, aspect);
        float width = distance(xy, z, 5, 17, aspect);
        if (length < 0.065f || width < 0.035f || !inside(xy, 8, 0) || !inside(xy, 4, 0)) {
            reset();
            return false;
        }
        float centerX = (xy[0] + xy[10] + xy[18] + xy[34]) * 0.25f;
        float centerY = (xy[1] + xy[11] + xy[19] + xy[35]) * 0.25f;
        float travel = (float) Math.hypot(centerX - palmX, (centerY - palmY) * aspect);
        long elapsed = time - last;
        if (last >= 0 && (elapsed > 180 * MS || travel > 0.75f * scale
                || length > scale * 1.6f || scale > length * 1.6f)) {
            // A replacement hand or a stale observation must never inherit a press.
            reset();
            return false;
        }
        boolean first = last < 0;
        last = time;
        float dt = elapsed / 1_000_000_000f;
        float palmBlend = first ? 1 : dt / (0.035f + dt);
        palmX += (centerX - palmX) * palmBlend;
        palmY += (centerY - palmY) * palmBlend;
        scale += (length - scale) * palmBlend;
        gap = distance(xy, z, 4, 8, aspect) / scale;

        boolean clear = inside(xy, 4, 0.025f) && inside(xy, 8, 0.025f)
                && inside(xy, 0, 0) && inside(xy, 5, 0) && inside(xy, 17, 0);
        if (!clear) {
            if (down) {
                reset();
                return false;
            }
            armed = false;
            opened = closing = -1;
        }

        if (down) {
            if (gap <= OPEN) {
                releasing = -1;
            } else if (releasing < 0) {
                releasing = time;
            } else if (time - releasing >= 30 * MS) {
                down = false;
                releasing = -1;
                opened = time;
                armed = false;
                return true;
            }
            // Keep the selection still through finger motion. Only the palm drives a drag.
            if (releasing < 0) {
                x = clamp(anchorX + palmX - anchorPalmX);
                y = clamp(anchorY + palmY - anchorPalmY);
            }
            return true;
        }

        if (clear && gap > OPEN) {
            if (opened < 0) opened = time;
            if (time - opened >= 35 * MS) armed = true;
        } else {
            opened = -1;
        }
        if (armed && gap < CONTACT && travel >= 0.4f * scale) {
            // A fast sweep into contact needs a fresh open hand before it can press.
            armed = false;
        }
        if (armed && gap < CONTACT) {
            if (closing < 0) {
                closing = time;
                anchorX = x;
                anchorY = y;
            } else if (time - closing >= 22 * MS) {
                down = true;
                closing = -1;
                anchorPalmX = palmX;
                anchorPalmY = palmY;
            }
            return true;
        }
        closing = -1;

        // Shorten the smoothing window during a sweep, then settle when the tip stops.
        float error = (float) Math.hypot(xy[16] - x, (xy[17] - y) * aspect);
        float window = 0.012f + 0.075f / (1 + 16 * error / scale);
        float blend = first ? 1 : dt / (window + dt);
        x += (xy[16] - x) * blend;
        y += (xy[17] - y) * blend;
        return true;
    }

    private static float clamp(float value) {
        return Math.max(0, Math.min(1, value));
    }
}
