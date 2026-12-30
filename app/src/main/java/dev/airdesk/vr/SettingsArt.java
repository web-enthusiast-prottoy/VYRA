package dev.airdesk.vr;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;

import java.util.HashMap;
import java.util.Map;

/** Floating Dock artwork from design/settings/studio.html, in the original view boxes. */
final class SettingsArt {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Map<String, Path> icons = new HashMap<>();
    private final DashPathEffect orbit = new DashPathEffect(new float[]{2, 5}, 0);
    private final Path dots = new Path();
    private final Path handHighlights = new Path();
    private final Path[] fingers = new Path[4];
    private final Shader[] ice = new Shader[4];
    private final Shader[] edges = new Shader[4];
    private final Shader contact = new RadialGradient(61, 77, 31,
            new int[]{0xffffffff, 0xffafffff, 0x707aeeff, 0x0055e6ff},
            new float[]{0, .17f, .42f, 1}, Shader.TileMode.CLAMP);
    private final Shader shadow = ellipse(150, 146, 114, 13, 0xad0a0729, 0x000a0729);
    private final Shader reflection = ellipse(78, 62, 56, 47, 0x8c46e6fc, 0x0008102c);
    private final Shader rim = rimGradient(10.5f, 136);
    private final Shader innerRim = rimGradient(22.5f, 126);
    private final Shader glass = new LinearGradient(.26f, .02f, .7f, 1,
            new int[]{0xff526992, 0xff232c4c, 0xff10132a, 0xff24203f, 0xff885caa},
            new float[]{0, .18f, .5f, .75f, 1}, Shader.TileMode.CLAMP);
    private final Path frame = new Path();
    private final Path lens = new Path();
    private final Path inset = new Path();
    private final Path glare = new Path();
    private final Path glints = new Path();
    private final Path highlights = new Path();

    SettingsArt() {
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        buildIcons();
        buildVisor();
        buildHand();
    }

    private static Shader rimGradient(float top, float bottom) {
        return new LinearGradient(0, top, 0, bottom,
                new int[]{0xffffffff, 0xffdbe3f5, 0xff848ca8, 0xffe4e8f8, 0xff8d91a2},
                new float[]{0, .23f, .52f, .8f, 1}, Shader.TileMode.CLAMP);
    }

    private static Shader ellipse(float x, float y, float rx, float ry, int center, int edge) {
        Shader shader = new RadialGradient(0, 0, 1, center, edge, Shader.TileMode.CLAMP);
        Matrix matrix = new Matrix();
        matrix.setScale(rx, ry);
        matrix.postTranslate(x, y);
        shader.setLocalMatrix(matrix);
        return shader;
    }

    // The studio gradients are relative to the bounds of each individual shape.
    private static void gradientBounds(Shader shader, float left, float top, float right, float bottom) {
        Matrix matrix = new Matrix();
        matrix.setScale(right - left, bottom - top);
        matrix.postTranslate(left, top);
        shader.setLocalMatrix(matrix);
    }

    private void fill(int color, Shader shader) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        paint.setShader(shader);
    }

    private void stroke(int color, float width) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setColor(color);
        paint.setShader(null);
    }

    private static void begin(Canvas c, float x, float y, float width, float boxWidth, float boxHeight) {
        c.save();
        c.translate(x, y);
        c.scale(width / boxWidth, width / boxWidth);
        c.translate(-boxWidth / 2, -boxHeight / 2);
    }

    private void buildVisor() {
        frame.moveTo(18, 84);
        frame.quadTo(12, 24, 62, 17);
        frame.quadTo(150, 4, 238, 17);
        frame.quadTo(288, 24, 282, 84);
        frame.lineTo(273, 102);
        frame.quadTo(247, 146, 202, 133);
        frame.quadTo(186, 129, 166, 113);
        frame.quadTo(150, 102, 134, 113);
        frame.quadTo(114, 129, 98, 133);
        frame.quadTo(53, 146, 27, 102);
        frame.close();

        lens.moveTo(23, 74);
        lens.cubicTo(23, 33, 47, 25, 80, 22);
        lens.quadTo(150, 15, 220, 22);
        lens.cubicTo(253, 25, 277, 33, 277, 74);
        lens.cubicTo(277, 111, 255, 131, 221, 131);
        lens.cubicTo(191, 131, 177, 100, 150, 100);
        lens.cubicTo(123, 100, 109, 131, 79, 131);
        lens.cubicTo(45, 131, 23, 111, 23, 74);
        lens.close();
        gradientBounds(glass, 23, 18.5f, 277, 131);

        inset.moveTo(28, 74);
        inset.cubicTo(28, 38, 47, 29, 80, 26);
        inset.quadTo(150, 19, 220, 26);
        inset.cubicTo(253, 29, 272, 38, 272, 74);
        inset.cubicTo(272, 106, 255, 126, 221, 126);
        inset.cubicTo(191, 126, 177, 95, 150, 95);
        inset.cubicTo(123, 95, 109, 126, 79, 126);
        inset.cubicTo(45, 126, 28, 106, 28, 74);
        inset.close();

        glare.moveTo(33, 61);
        glare.quadTo(39, 33, 78, 31);
        glare.quadTo(140, 23, 209, 30);
        glare.quadTo(104, 31, 72, 52);
        glare.quadTo(52, 62, 34, 87);
        glare.close();
        glints.moveTo(38, 51);
        glints.quadTo(47, 34, 81, 31);
        glints.lineTo(113, 29);
        highlights.moveTo(190, 111);
        highlights.quadTo(229, 139, 253, 110);
    }

    void visor(Canvas c, float centerX, float centerY, float width) {
        begin(c, centerX, centerY, width, 300, 165);
        fill(0xffffffff, shadow);
        c.drawOval(36, 133, 264, 159, paint);
        fill(0xffffffff, rim);
        c.drawPath(frame, paint);
        stroke(0xffffffff, 1);
        c.drawPath(frame, paint);
        fill(0xffffffff, glass);
        c.drawPath(lens, paint);
        stroke(0xff03081c, 4);
        c.drawPath(lens, paint);
        stroke(0x7affffff, 1);
        paint.setShader(innerRim);
        c.drawPath(inset, paint);
        fill(0xffffffff, reflection);
        c.drawOval(22, 15, 134, 109, paint);
        fill(0x2bf3fcff, null);
        c.drawPath(glare, paint);
        stroke(0xffe2f7ff, 2.4f);
        c.drawPath(glints, paint);
        stroke(0xbffaccff, 2);
        paint.setStrokeCap(Paint.Cap.BUTT);
        c.drawPath(highlights, paint);
        paint.setStrokeCap(Paint.Cap.ROUND);
        fill(0xff6fffea, null);
        c.drawCircle(64, 98, 3, paint);
        c.drawCircle(236, 98, 3, paint);
        c.restore();
    }

    private void finger(int index, Path path, float left, float top, float right, float bottom) {
        fingers[index] = path;
        ice[index] = new LinearGradient(0, 0, .8f, .5f,
                new int[]{0xe6e7fdff, 0x70c5f5ff, 0x36abb5ff, 0x217451e6},
                new float[]{0, .28f, .64f, 1}, Shader.TileMode.CLAMP);
        edges[index] = new LinearGradient(0, .85f, .93f, .15f,
                new int[]{0xff75ecff, 0xffffffff, 0xa6e0baff},
                new float[]{0, .48f, 1}, Shader.TileMode.CLAMP);
        gradientBounds(ice[index], left, top, right, bottom);
        gradientBounds(edges[index], left, top, right, bottom);
    }

    private void buildHand() {
        for (int y = 4; y < 160; y += 15) {
            for (int x = 4; x < 244; x += 15) dots.addCircle(x, y, .9f, Path.Direction.CW);
        }
        Path p = new Path();
        p.moveTo(248, 74);
        p.quadTo(191, 30, 165, 22);
        p.quadTo(142, 14, 118, 22);
        p.lineTo(75, 36);
        p.cubicTo(46, 44, 48, 64, 64, 64);
        p.quadTo(78, 63, 87, 56);
        p.lineTo(123, 48);
        p.quadTo(138, 45, 152, 58);
        p.lineTo(166, 76);
        p.quadTo(145, 69, 133, 74);
        p.quadTo(111, 83, 97, 91);
        p.lineTo(75, 91);
        p.cubicTo(54, 89, 46, 100, 56, 110);
        p.quadTo(63, 116, 76, 117);
        p.lineTo(113, 123);
        p.quadTo(130, 125, 149, 122);
        p.quadTo(174, 121, 195, 137);
        p.lineTo(245, 181);
        finger(0, p, 51.72f, 18, 248, 181);

        p = new Path();
        p.moveTo(235, 75);
        p.quadTo(188, 36, 161, 36);
        p.quadTo(148, 35, 135, 53);
        p.lineTo(119, 72);
        p.quadTo(108, 88, 123, 91);
        p.quadTo(135, 93, 147, 80);
        p.lineTo(159, 70);
        p.quadTo(178, 89, 199, 97);
        finger(1, p, 114.35f, 35.95f, 235, 97);

        p = new Path();
        p.moveTo(235, 90);
        p.quadTo(205, 63, 186, 60);
        p.quadTo(168, 56, 157, 69);
        p.lineTo(143, 89);
        p.quadTo(136, 103, 151, 105);
        p.quadTo(161, 106, 176, 88);
        p.quadTo(186, 101, 205, 109);
        finger(2, p, 140.77f, 59.06f, 235, 109);

        p = new Path();
        p.moveTo(237, 109);
        p.quadTo(201, 80, 190, 83);
        p.quadTo(180, 84, 172, 98);
        p.quadTo(162, 116, 178, 117);
        p.quadTo(187, 117, 194, 108);
        p.lineTo(211, 126);
        finger(3, p, 168.15f, 82.72f, 237, 126);

        handHighlights.moveTo(56, 54);
        handHighlights.quadTo(59, 45, 75, 41);
        handHighlights.lineTo(117, 26);
        handHighlights.quadTo(128, 22, 138, 23);
        handHighlights.moveTo(58, 102);
        handHighlights.quadTo(62, 95, 74, 95);
        handHighlights.lineTo(97, 96);
    }

    void handArt(Canvas c, float centerX, float centerY, float width) {
        begin(c, centerX, centerY, width, 244, 160);
        c.clipRect(0, 0, 244, 160);
        fill(0x31ffffff, null);
        c.drawPath(dots, paint);
        c.translate(4, 1);
        c.rotate(-14, 77, 79);
        stroke(0x99b9f6ff, 1.1f);
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setPathEffect(orbit);
        c.drawCircle(61, 77, 50, paint);
        paint.setPathEffect(null);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setAlpha(99);
        c.drawCircle(61, 77, 34, paint);
        for (int i = 0; i < fingers.length; i++) {
            fill(0xffffffff, ice[i]);
            c.drawPath(fingers[i], paint);
            stroke(0xffffffff, 1.7f);
            paint.setShader(edges[i]);
            c.drawPath(fingers[i], paint);
        }
        stroke(0xfff8ffff, 2.2f);
        c.drawPath(handHighlights, paint);
        fill(0xffffffff, contact);
        c.drawCircle(61, 77, 31, paint);
        fill(0xffffffff, null);
        c.drawCircle(61, 77, 5, paint);
        fill(0xffe7ffff, null);
        c.drawCircle(120, 36, 2.7f, paint);
        c.drawCircle(102, 104, 2.7f, paint);
        c.restore();
    }

    private Path iconPath(String key) {
        Path path = new Path();
        icons.put(key, path);
        return path;
    }

    private static void line(Path p, float x, float y, float endX, float endY) {
        p.moveTo(x, y);
        p.lineTo(endX, endY);
    }

    private static void circle(Path p, float x, float y, float radius) {
        p.addCircle(x, y, radius, Path.Direction.CW);
    }

    private static void arc(Path p, float x, float y, float r, float start, float sweep) {
        p.addArc(x - r, y - r, x + r, y + r, start, sweep);
    }

    private void buildIcons() {
        Path p = iconPath("hand");
        p.moveTo(6.5f, 12);
        p.lineTo(6.5f, 6);
        p.arcTo(6.5f, 4.45f, 9.6f, 7.55f, 180, 180, false);
        p.lineTo(9.6f, 10.4f);
        p.lineTo(9.6f, 3.4f);
        p.arcTo(9.6f, 1.85f, 12.7f, 4.95f, 180, 180, false);
        p.lineTo(12.7f, 10.4f);
        p.lineTo(12.7f, 4.4f);
        p.arcTo(12.7f, 2.85f, 15.8f, 5.95f, 180, 180, false);
        p.lineTo(15.8f, 10.6f);
        p.lineTo(15.8f, 6.4f);
        p.arcTo(15.8f, 4.85f, 18.9f, 7.95f, 180, 180, false);
        p.lineTo(18.9f, 14);
        p.cubicTo(18.9f, 18.8f, 16.2f, 21.8f, 11.9f, 21.8f);
        p.cubicTo(9.1f, 21.8f, 7.3f, 20.9f, 5.7f, 18.5f);
        p.lineTo(2.3f, 13);
        p.arcTo(1.98f, 10.28f, 5.42f, 13.72f, 144.46f, 180, false);
        p.lineTo(7, 13.4f);

        p = iconPath("head");
        p.moveTo(2, 12.6f);
        p.cubicTo(2, 9.6f, 2.8f, 7.5f, 5, 6.7f);
        p.cubicTo(7.2f, 5.9f, 9.8f, 5.7f, 12, 5.7f);
        p.cubicTo(14.2f, 5.7f, 16.8f, 5.9f, 19, 6.7f);
        p.cubicTo(21.2f, 7.5f, 22, 9.6f, 22, 12.6f);
        p.cubicTo(22, 16, 20.4f, 18.3f, 17.8f, 18.3f);
        p.cubicTo(15.5f, 18.3f, 14.2f, 16, 12, 16);
        p.cubicTo(9.8f, 16, 8.5f, 18.3f, 6.2f, 18.3f);
        p.cubicTo(3.6f, 18.3f, 2, 16, 2, 12.6f);
        p.close();
        p.moveTo(6, 9.7f);
        p.quadTo(7.2f, 9, 9.8f, 9);

        p = iconPath("desk");
        p.addRoundRect(3, 4, 21, 18, 2, 2, Path.Direction.CW);
        line(p, 3, 9, 21, 9);
        line(p, 9, 9, 9, 18);
        line(p, 6, 6.5f, 6.2f, 6.5f);
        line(p, 9, 6.5f, 9.2f, 6.5f);

        p = iconPath("sun");
        circle(p, 12, 12, 5);
        line(p, 12, 1.5f, 12, 3.8f);
        line(p, 12, 20.2f, 12, 22.5f);
        line(p, 1.5f, 12, 3.8f, 12);
        line(p, 20.2f, 12, 22.5f, 12);
        line(p, 4.6f, 4.6f, 6.2f, 6.2f);
        line(p, 17.8f, 17.8f, 19.4f, 19.4f);
        line(p, 4.6f, 19.4f, 6.2f, 17.8f);
        line(p, 17.8f, 6.2f, 19.4f, 4.6f);

        p = iconPath("stats");
        line(p, 4, 19, 4, 9);
        line(p, 9, 19, 9, 4);
        line(p, 15, 19, 15, 12);
        line(p, 20, 19, 20, 6);

        p = iconPath("pulse");
        p.addRect(9, 5, 15, 19, Path.Direction.CW);
        line(p, 5.4f, 8, 5.4f, 16);
        line(p, 2, 10, 2, 14);
        line(p, 18.6f, 8, 18.6f, 16);
        line(p, 22, 10, 22, 14);

        p = iconPath("cam");
        p.moveTo(4, 6);
        p.lineTo(7, 6);
        p.lineTo(8.6f, 4);
        p.lineTo(15.4f, 4);
        p.lineTo(17, 6);
        p.lineTo(20, 6);
        p.arcTo(18, 6, 22, 10, -90, 90, false);
        p.lineTo(22, 18);
        p.arcTo(18, 16, 22, 20, 0, 90, false);
        p.lineTo(4, 20);
        p.arcTo(2, 16, 6, 20, 90, 90, false);
        p.lineTo(2, 8);
        p.arcTo(2, 6, 6, 10, 180, 90, false);
        p.close();
        circle(p, 12, 13, 4.4f);

        p = iconPath("gain");
        p.moveTo(7, 14);
        p.lineTo(7, 9);
        p.arcTo(7, 4, 17, 14, 180, 180, false);
        p.lineTo(17, 14);
        p.moveTo(8, 17);
        p.quadTo(12, 23, 16, 17);
        p.moveTo(4, 10);
        p.quadTo(0, 13, 4, 15);
        p.quadTo(8, 17, 18, 15);
        p.quadTo(24, 13, 20, 10);
        p.moveTo(3, 18);
        p.lineTo(4, 15);
        p.lineTo(7, 14);

        p = iconPath("motion");
        arc(p, 14, 11.325f, 7, -64.62f, 309.25f);
        arc(p, 9.317f, 12, 6, -123.56f, -112.89f);
        arc(p, 10.762f, 12, 9, -153.61f, -52.78f);
        p.moveTo(14, 9);
        p.lineTo(14, 12);
        p.lineTo(16, 13.5f);

        p = iconPath("dwell");
        p.moveTo(4, 3);
        p.lineTo(4, 18);
        p.lineTo(8.6f, 14.8f);
        p.lineTo(11.9f, 20.9f);
        p.lineTo(15, 19.2f);
        p.lineTo(11.8f, 13.1f);
        p.lineTo(17.3f, 12.7f);
        p.close();
        arc(p, 12.53f, 11.864f, 8, -79.41f, 58.44f);

        p = iconPath("speed");
        arc(p, 12, 12.897f, 10, 149.32f, 241.37f);
        line(p, 12, 14, 17, 8);
        line(p, 4, 12, 5.4f, 12);
        line(p, 7, 7, 8, 8);
        line(p, 12, 5, 12, 6.5f);
        line(p, 18.5f, 12, 20, 12);
        circle(p, 12, 14, 1.5f);

        p = iconPath("tune");
        line(p, 3, 6, 7, 6);
        line(p, 11, 6, 21, 6);
        line(p, 3, 12, 13, 12);
        line(p, 17, 12, 21, 12);
        line(p, 3, 18, 8, 18);
        line(p, 12, 18, 21, 18);
        circle(p, 9, 6, 2);
        circle(p, 15, 12, 2);
        circle(p, 10, 18, 2);

        p = iconPath("check");
        p.moveTo(5, 12);
        p.lineTo(9, 16);
        p.lineTo(19, 6);
        p = iconPath("x");
        line(p, 6, 6, 18, 18);
        line(p, 6, 18, 18, 6);
        p = iconPath("next");
        p.moveTo(9, 5);
        p.lineTo(16, 12);
        p.lineTo(9, 19);
        p = iconPath("arrow");
        line(p, 4, 12, 20, 12);
        p.moveTo(13, 5);
        p.lineTo(20, 12);
        p.lineTo(13, 19);

        p = iconPath("focus");
        p.moveTo(3, 9);
        p.lineTo(3, 6);
        p.quadTo(3, 3, 6, 3);
        p.lineTo(9, 3);
        p.moveTo(15, 3);
        p.lineTo(18, 3);
        p.quadTo(21, 3, 21, 6);
        p.lineTo(21, 9);
        p.moveTo(3, 15);
        p.lineTo(3, 18);
        p.quadTo(3, 21, 6, 21);
        p.lineTo(9, 21);
        p.moveTo(15, 21);
        p.lineTo(18, 21);
        p.quadTo(21, 21, 21, 18);
        p.lineTo(21, 15);
        circle(p, 12, 12, 4);

        p = iconPath("pinch");
        p.moveTo(13, 13);
        p.lineTo(13, 3);
        p.arcTo(9.7f, 1.35f, 13, 4.65f, 0, -180, false);
        p.lineTo(9.7f, 11);
        p.lineTo(8.7f, 9.7f);
        p.arcTo(5.1f, 8.9f, 9.1f, 12.9f, -36.87f, -180, false);
        p.lineTo(9.3f, 18.4f);
        p.quadTo(11.3f, 21.6f, 15.3f, 21.6f);
        p.cubicTo(19.4f, 21.6f, 21.3f, 18.8f, 21.3f, 15.2f);
        p.lineTo(21.3f, 12.2f);
        p.arcTo(18.46f, 10.78f, 21.3f, 13.62f, 0, -180, false);
        p.lineTo(18.46f, 10.4f);
        p.arcTo(15.66f, 9, 18.46f, 11.8f, 0, -180, false);
        p.lineTo(15.66f, 9);
        p.arcTo(13, 7.67f, 15.66f, 10.33f, 0, -180, false);
        p.moveTo(6, 7);
        p.lineTo(4, 8);
        p.lineTo(2, 7);
        line(p, 4, 8, 4, 2);

        p = iconPath("record");
        circle(p, 12, 12, 10);
        circle(p, 12, 12, 4);
        p = iconPath("reset");
        p.moveTo(3, 4);
        p.lineTo(3, 10);
        p.lineTo(9, 10);
        arc(p, 11.701f, 12.22f, 8.4f, -164.68f, 317.93f);

        p = iconPath("expand");
        p.moveTo(4, 9);
        p.lineTo(4, 4);
        p.lineTo(9, 4);
        p.moveTo(15, 4);
        p.lineTo(20, 4);
        p.lineTo(20, 9);
        p.moveTo(4, 15);
        p.lineTo(4, 20);
        p.lineTo(9, 20);
        p.moveTo(15, 20);
        p.lineTo(20, 20);
        p.lineTo(20, 15);

        p = iconPath("view");
        p.addRoundRect(2, 5, 22, 19, 2, 2, Path.Direction.CW);
        line(p, 12, 5, 12, 19);
        p = iconPath("keyboard");
        p.addRoundRect(2, 5, 22, 19, 2, 2, Path.Direction.CW);
        for (int x = 6; x <= 18; x += 4) {
            line(p, x, 9, x + .1f, 9);
            line(p, x, 12, x + .1f, 12);
        }
        line(p, 8, 15, 16, 15);

        icons.put("preset", icons.get("desk"));
        icons.put("align", icons.get("focus"));
        icons.put("resolution", icons.get("view"));
        icons.put("more", icons.get("tune"));
    }

    void icon(Canvas c, String key, float centerX, float centerY, float size, int color) {
        Path path = icons.get(key);
        if (path == null) return;
        begin(c, centerX, centerY, size, 24, 24);
        float weight = 1.85f;
        switch (key) {
            case "x": weight = 2.2f; break;
            case "next": weight = 2.4f; break;
            case "arrow": weight = 2; break;
        }
        stroke(color, weight);
        c.drawPath(path, paint);
        c.restore();
    }
}
