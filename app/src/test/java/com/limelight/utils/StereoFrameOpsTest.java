package com.limelight.utils;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.util.Arrays;

public class StereoFrameOpsTest {

    private static ByteBuffer direct(byte[] data) {
        ByteBuffer b = ByteBuffer.allocateDirect(data.length);
        b.put(data);
        b.rewind();
        return b;
    }

    private static ByteBuffer solidRgba(int w, int h, int r, int g, int b) {
        byte[] data = new byte[w * h * 4];
        for (int i = 0; i < w * h; i++) {
            data[i * 4] = (byte) r;
            data[i * 4 + 1] = (byte) g;
            data[i * 4 + 2] = (byte) b;
            data[i * 4 + 3] = (byte) 255;
        }
        return direct(data);
    }

    @Test
    public void rgbaToRgb_dropsAlphaAndKeepsPositions() {
        ByteBuffer rgba = direct(new byte[]{1, 2, 3, 4, 5, 6, 7, 8});
        ByteBuffer rgb = ByteBuffer.allocateDirect(6);
        StereoFrameOps.rgbaToRgb(rgba, rgb, 2);

        byte[] out = new byte[6];
        rgb.get(out);
        assertArrayEquals(new byte[]{1, 2, 3, 5, 6, 7}, out);
        assertEquals(0, rgba.position());
    }

    @Test
    public void rgbaToGray_matchesOpenCvWeights() {
        int[] gray = new int[1];
        StereoFrameOps.rgbaToGray(solidRgba(1, 1, 255, 0, 0), gray, 1);
        assertEquals(76, gray[0]);
        StereoFrameOps.rgbaToGray(solidRgba(1, 1, 0, 255, 0), gray, 1);
        assertEquals(150, gray[0]);
        StereoFrameOps.rgbaToGray(solidRgba(1, 1, 255, 255, 255), gray, 1);
        assertEquals(255, gray[0]);
    }

    @Test
    public void sobelEdges_flatImageHasNoEdges() {
        int[] gray = new int[16 * 16];
        Arrays.fill(gray, 90);
        int[] edges = new int[gray.length];
        StereoFrameOps.sobelEdges(gray, edges, 16, 16);
        for (int e : edges) {
            assertEquals(0, e);
        }
    }

    @Test
    public void sobelEdges_verticalStepSaturatesX() {
        int w = 8, h = 4;
        int[] gray = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = w / 2; x < w; x++) {
                gray[y * w + x] = 255;
            }
        }
        int[] edges = new int[gray.length];
        StereoFrameOps.sobelEdges(gray, edges, w, h);

        // gx = 4 * 255 saturates to 255, gy = 0: rint(127.5) rounds to even, 128
        assertEquals(128, edges[w / 2 - 1]);
        assertEquals(128, edges[w / 2]);
        assertEquals(0, edges[0]);
        assertEquals(0, edges[w - 1]);
    }

    @Test
    public void correlation_identicalIsOneAndFlatFallsBackToOne() {
        int[] a = {1, 5, 9, 2, 0, 7};
        assertEquals(1.0, StereoFrameOps.correlation(a, a.clone()), 1e-12);

        int[] flat = {3, 3, 3, 3};
        assertEquals(1.0, StereoFrameOps.correlation(flat, new int[]{1, 2, 3, 4}), 1e-12);

        int[] inverse = {7, 0, 2, 9, 5, 1};
        double r = StereoFrameOps.correlation(new int[]{1, 5, 9, 2, 0, 7}, inverse);
        assertEquals(true, r < 0);
    }

    @Test
    public void sceneChange_sameFrameIsZeroAndDifferentFrameIsNot() {
        StereoFrameOps.SceneChangeDetector detector = new StereoFrameOps.SceneChangeDetector(16, 16);
        byte[] noise = new byte[16 * 16 * 4];
        new java.util.Random(1).nextBytes(noise);

        assertEquals(0.0, detector.difference(direct(noise), direct(noise.clone())), 1e-12);
        double changed = detector.difference(direct(noise), solidRgba(16, 16, 10, 200, 30));
        assertEquals(true, changed > 0.5);
        assertEquals(1.0, detector.difference(null, direct(noise)), 0);
    }

    @Test
    public void normalizeMinMax_stretchesAndFlatBecomesZero() {
        int[] out = new int[3];
        StereoFrameOps.DepthSmoother.normalizeMinMax(direct(new byte[]{10, 20, 30}), out);
        assertArrayEquals(new int[]{0, 128, 255}, out);

        StereoFrameOps.DepthSmoother.normalizeMinMax(direct(new byte[]{42, 42, 42}), out);
        assertArrayEquals(new int[]{0, 0, 0}, out);
    }

    @Test
    public void depthSmoother_firstFrameIsNormalizedAndFullSmoothingFollowsInput() {
        StereoFrameOps.DepthSmoother smoother = new StereoFrameOps.DepthSmoother(3);
        byte[] out = new byte[3];

        // 255 / 102 is exactly 2.5, so 51 lands on 127.5 and rounds to even, 128
        smoother.smooth(direct(new byte[]{0, 51, 102}), 0.005, out);
        assertArrayEquals(new byte[]{0, (byte) 128, (byte) 255}, out);

        smoother.smooth(direct(new byte[]{102, 51, 0}), 1.0, out);
        assertArrayEquals(new byte[]{(byte) 255, (byte) 128, 0}, out);
    }

    @Test
    public void depthSmoother_lowSmoothingMovesSlowlyTowardNewDepth() {
        StereoFrameOps.DepthSmoother smoother = new StereoFrameOps.DepthSmoother(2);
        byte[] out = new byte[2];
        smoother.smooth(direct(new byte[]{0, 100}), 0.1, out);
        smoother.smooth(direct(new byte[]{100, 0}), 0.1, out);

        // Max diff 255, so the threshold is 22: both pixels blend 10% toward the new value.
        // The weights are floats like OpenCV's: 255 * 0.1f is just over 25.5, and
        // 255 * 0.9f lands on exactly 229.5 in float, which rounds to even.
        assertEquals(26, out[0] & 0xFF);
        assertEquals(230, out[1] & 0xFF);
    }

    @Test
    public void reflectedPadding_keepsSolidColorAndFlipsTheMiddle() {
        int size = 256, stride = size * 3;

        byte[] solid = new byte[size * stride];
        Arrays.fill(solid, (byte) 77);
        ByteBuffer buf = direct(solid);
        ReflectivePaddingInt8Minimal.applyReflectedPadding(buf);
        byte[] out = new byte[solid.length];
        buf.get(out);
        for (byte b : out) {
            assertEquals(77, b & 0xFF);
        }

        byte[] rows = new byte[size * stride];
        for (int y = 0; y < size; y++) {
            Arrays.fill(rows, y * stride, (y + 1) * stride, (byte) y);
        }
        buf = direct(rows);
        ReflectivePaddingInt8Minimal.applyReflectedPadding(buf);
        buf.get(out);
        int band = (int) (size * 0.15);
        for (int y = band; y < size - band; y++) {
            assertEquals(size - 1 - y, out[y * stride] & 0xFF);
        }
    }
}
