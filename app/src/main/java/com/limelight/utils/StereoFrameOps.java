package com.limelight.utils;

import java.nio.ByteBuffer;

/**
 * Pixel math for the AI 3D renderer, in plain Java so the APK doesn't need to
 * ship OpenCV (23 MB per ABI) for a handful of operations on 256x256 frames.
 * Each step matches the OpenCV call it replaced, rounding included.
 * Buffers are read and written by absolute index, so their positions don't move.
 */
final class StereoFrameOps {
    private StereoFrameOps() {}

    // OpenCV's fixed-point BT.601 weights for RGB to gray, scaled by 2^14
    private static final int GRAY_R = 4899;
    private static final int GRAY_G = 9617;
    private static final int GRAY_B = 1868;
    private static final int GRAY_SHIFT = 14;

    private static final int BINS = 256;

    /** Imgproc.cvtColor(COLOR_RGBA2RGB) */
    static void rgbaToRgb(ByteBuffer rgba, ByteBuffer rgb, int pixels) {
        for (int i = 0, src = 0, dst = 0; i < pixels; i++, src += 4, dst += 3) {
            rgb.put(dst, rgba.get(src));
            rgb.put(dst + 1, rgba.get(src + 1));
            rgb.put(dst + 2, rgba.get(src + 2));
        }
    }

    /** Imgproc.cvtColor(COLOR_RGBA2GRAY) */
    static void rgbaToGray(ByteBuffer rgba, int[] gray, int pixels) {
        for (int i = 0, src = 0; i < pixels; i++, src += 4) {
            int r = rgba.get(src) & 0xFF;
            int g = rgba.get(src + 1) & 0xFF;
            int b = rgba.get(src + 2) & 0xFF;
            gray[i] = (r * GRAY_R + g * GRAY_G + b * GRAY_B + (1 << (GRAY_SHIFT - 1))) >> GRAY_SHIFT;
        }
    }

    // OpenCV's default border, BORDER_REFLECT_101: -1 maps to 1, n maps to n - 2
    private static int reflect101(int i, int n) {
        if (i < 0) {
            return -i;
        }
        if (i >= n) {
            return 2 * n - i - 2;
        }
        return i;
    }

    /**
     * 3x3 Sobel in x and in y (CV_16S), convertScaleAbs on each, then
     * addWeighted(0.5, 0.5): an 8-bit edge strength per pixel.
     */
    static void sobelEdges(int[] gray, int[] edges, int width, int height) {
        for (int y = 0; y < height; y++) {
            int up = reflect101(y - 1, height) * width;
            int mid = y * width;
            int down = reflect101(y + 1, height) * width;
            for (int x = 0; x < width; x++) {
                int left = reflect101(x - 1, width);
                int right = reflect101(x + 1, width);

                int gx = (gray[up + right] + 2 * gray[mid + right] + gray[down + right])
                        - (gray[up + left] + 2 * gray[mid + left] + gray[down + left]);
                int gy = (gray[down + left] + 2 * gray[down + x] + gray[down + right])
                        - (gray[up + left] + 2 * gray[up + x] + gray[up + right]);

                int ax = Math.min(Math.abs(gx), 255);
                int ay = Math.min(Math.abs(gy), 255);
                // At most 255, so no saturation needed. rint rounds halves to even, like cvRound.
                edges[mid + x] = (int) Math.rint((ax + ay) * 0.5);
            }
        }
    }

    /** Imgproc.calcHist with 256 bins over [0, 256) of 8-bit values */
    static void histogram(int[] values, int count, int[] hist) {
        java.util.Arrays.fill(hist, 0);
        for (int i = 0; i < count; i++) {
            hist[values[i]]++;
        }
    }

    /** Imgproc.compareHist(HISTCMP_CORREL) */
    static double correlation(int[] a, int[] b) {
        double s1 = 0, s2 = 0, s11 = 0, s12 = 0, s22 = 0;
        for (int i = 0; i < a.length; i++) {
            double va = a[i];
            double vb = b[i];
            s1 += va;
            s2 += vb;
            s11 += va * va;
            s12 += va * vb;
            s22 += vb * vb;
        }
        double scale = 1.0 / a.length;
        double num = s12 - s1 * s2 * scale;
        double denom2 = (s11 - s1 * s1 * scale) * (s22 - s2 * s2 * scale);
        return Math.abs(denom2) > Math.ulp(1.0) ? num / Math.sqrt(denom2) : 1.0;
    }

    /**
     * How different two RGBA frames look, from 0 (same) up to about 2: the mean
     * of (1 - correlation) of their gray histograms and of their edge histograms.
     * Keeps its scratch arrays, so use one instance per thread.
     */
    static final class SceneChangeDetector {
        private final int width;
        private final int height;
        private final int[] gray;
        private final int[] edges;
        private final int[] grayHistNew = new int[BINS];
        private final int[] grayHistOld = new int[BINS];
        private final int[] edgeHistNew = new int[BINS];
        private final int[] edgeHistOld = new int[BINS];

        SceneChangeDetector(int width, int height) {
            this.width = width;
            this.height = height;
            this.gray = new int[width * height];
            this.edges = new int[width * height];
        }

        private void histograms(ByteBuffer rgba, int[] grayHist, int[] edgeHist) {
            int pixels = width * height;
            rgbaToGray(rgba, gray, pixels);
            sobelEdges(gray, edges, width, height);
            histogram(gray, pixels, grayHist);
            histogram(edges, pixels, edgeHist);
        }

        double difference(ByteBuffer newFrame, ByteBuffer oldFrame) {
            if (newFrame == null || oldFrame == null || newFrame.capacity() != oldFrame.capacity()) {
                return 1.0;
            }
            histograms(newFrame, grayHistNew, edgeHistNew);
            histograms(oldFrame, grayHistOld, edgeHistOld);

            double grayDiff = 1.0 - correlation(grayHistNew, grayHistOld);
            double edgeDiff = 1.0 - correlation(edgeHistNew, edgeHistOld);
            return 0.5 * grayDiff + 0.5 * edgeDiff;
        }
    }

    /**
     * Stretches each depth map to the full 0..255 range, then blends it into the
     * previous result so depth doesn't flicker. Pixels that barely moved take the
     * new value; the rest move toward it by the smoothing factor.
     * Keeps the previous frame, so use one instance per stream.
     */
    static final class DepthSmoother {
        private final int[] normalized;
        private final int[] previous;
        private boolean hasPrevious;

        DepthSmoother(int pixels) {
            normalized = new int[pixels];
            previous = new int[pixels];
        }

        /** Core.normalize(NORM_MINMAX, 0, 255) of an 8-bit map */
        static void normalizeMinMax(ByteBuffer src, int[] dst) {
            int min = 255;
            int max = 0;
            for (int i = 0; i < dst.length; i++) {
                int v = src.get(i) & 0xFF;
                if (v < min) min = v;
                if (v > max) max = v;
            }
            // OpenCV converts 8-bit data with float scale and shift; a flat map comes out all 0
            float scale = max > min ? 255.0f / (max - min) : 0.0f;
            float shift = -min * scale;
            for (int i = 0; i < dst.length; i++) {
                int v = (int) Math.rint((src.get(i) & 0xFF) * scale + shift);
                dst[i] = Math.max(0, Math.min(255, v));
            }
        }

        /** Smooths {@code rawDepth} and writes the result into {@code out}. */
        void smooth(ByteBuffer rawDepth, double smoothing, byte[] out) {
            normalizeMinMax(rawDepth, normalized);
            int pixels = normalized.length;

            if (!hasPrevious) {
                System.arraycopy(normalized, 0, previous, 0, pixels);
                hasPrevious = true;
            }

            int maxDiff = 0;
            for (int i = 0; i < pixels; i++) {
                int d = Math.abs(normalized[i] - previous[i]);
                if (d > maxDiff) maxDiff = d;
            }

            // THRESH_BINARY_INV on 8-bit data floors the threshold and keeps diff <= threshold
            double threshold = Math.max(1, maxDiff * (1.0 - smoothing) * 0.1);
            int limit = (int) Math.floor(threshold);
            float alpha = (float) smoothing;
            float beta = (float) (1.0 - smoothing);

            for (int i = 0; i < pixels; i++) {
                int current = normalized[i];
                if (Math.abs(current - previous[i]) <= limit) {
                    previous[i] = current;
                } else {
                    int blended = (int) Math.rint(current * alpha + previous[i] * beta);
                    previous[i] = Math.max(0, Math.min(255, blended));
                }
                out[i] = (byte) previous[i];
            }
        }
    }
}
