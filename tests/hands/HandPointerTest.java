package dev.airdesk.vr;

/** Run with java -ea dev.airdesk.vr.HandPointerTest after compiling with HandPointer.java. */
public final class HandPointerTest {
    private final HandPointer pointer = new HandPointer();
    private final float[] xy = new float[42];
    private final float[] z = new float[21];
    private long clock;

    private boolean frame(int ms, float palmX, float gap) {
        clock += ms * 1_000_000L;
        for (int i = 0; i < 21; i++) {
            xy[i * 2] = palmX;
            xy[i * 2 + 1] = 0.5f;
        }
        xy[1] = 0.7f;
        xy[10] -= 0.08f;
        xy[34] += 0.08f;
        xy[16] -= 0.08f;
        xy[17] = 0.3f;
        xy[8] = xy[16] + 0.2f * gap;
        xy[9] = xy[17];
        return pointer.update(xy, z, 1, clock);
    }

    private void pinch() {
        assert frame(33, 0.5f, 0.8f);
        assert frame(33, 0.5f, 0.8f);
        assert frame(33, 0.5f, 0.8f);
        assert frame(33, 0.5f, 0.12f) && !pointer.down;
        assert frame(33, 0.5f, 0.12f) && pointer.down;
    }

    private void intentionalPress() {
        pinch();
        float anchor = pointer.x;
        assert frame(33, 0.5f, 0.40f) && pointer.down;
        assert pointer.x == anchor;
        assert frame(33, 0.5f, 0.50f) && pointer.down;
        assert frame(33, 0.5f, 0.22f) && pointer.down;
        assert frame(33, 0.55f, 0.22f) && pointer.down;
        assert pointer.x > anchor + 0.02f;
        float drag = pointer.x;
        assert frame(33, 0.55f, 0.65f) && pointer.down;
        assert frame(33, 0.55f, 0.65f) && !pointer.down;
        assert pointer.x == drag;
    }

    private void suppressAccidents() {
        for (int i = 0; i < 6; i++) assert frame(33, 0.5f, 0.1f) && !pointer.down;
        assert frame(60, 0.5f, 0.8f);
        assert frame(60, 0.5f, 0.8f);
        assert frame(60, 0.5f, 0.1f) && !pointer.down;
        assert frame(60, 0.5f, 0.8f) && !pointer.down;
        z[4] = 0.15f;
        assert frame(33, 0.5f, 0) && pointer.gap > 0.7f;
        assert frame(33, 0.5f, 0) && !pointer.down;
        z[4] = 0;
        assert !frame(33, 0.10f, 0.1f);
        for (int i = 0; i < 6; i++) assert frame(33, 0.10f, 0.1f) && !pointer.down;
    }

    private void sweepDoesNotPress() {
        assert frame(33, 0.5f, 0.8f);
        assert frame(33, 0.5f, 0.8f);
        assert frame(33, 0.5f, 0.8f);
        assert frame(33, 0.60f, 0.1f);
        for (int i = 0; i < 6; i++) assert frame(33, 0.60f, 0.1f) && !pointer.down;
    }

    private void lossCancels() {
        pinch();
        assert !frame(200, 0.5f, 0.7f) && !pointer.down;
        pinch();
        assert !frame(33, 0.8f, 0.1f) && !pointer.down;
        pinch();
        z[4] = Float.NaN;
        assert !frame(33, 0.5f, 0.1f) && !pointer.down;
        z[4] = 0;
        pinch();
        pointer.reset();
        assert frame(33, 0.5f, 0.1f) && !pointer.down;
        assert frame(33, 0.5f, 0.1f) && !pointer.down;
    }

    public static void main(String[] args) {
        if (!HandPointerTest.class.desiredAssertionStatus()) {
            throw new IllegalStateException("Enable assertions with -ea");
        }
        new HandPointerTest().intentionalPress();
        new HandPointerTest().suppressAccidents();
        new HandPointerTest().sweepDoesNotPress();
        new HandPointerTest().lossCancels();
        System.out.println("Hand pointer tests passed");
    }
}
