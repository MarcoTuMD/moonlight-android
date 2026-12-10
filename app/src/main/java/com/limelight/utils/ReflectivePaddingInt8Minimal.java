package com.limelight.utils;

import java.nio.ByteBuffer;

public class ReflectivePaddingInt8Minimal {

    private static final int SIZE = 256;
    private static final int CHANNELS = 3;
    private static final int STRIDE = SIZE * CHANNELS;

    // OpenCV's 7-tap Gaussian for sigma 0, in 1/256 units (its 8-bit blur is bit-exact with these)
    private static final int[] GAUSS_7 = {8, 28, 56, 72, 56, 28, 8};
    private static final int GAUSS_RADIUS = 3;

    /**
     * In-place Reflected Padding + Feather + Blur auf ByteBuffer (INT8 RGB)
     * The top and bottom bands are replaced by a blurred mirror of the rows next
     * to them, fading in from the edge, then the whole image is flipped vertically.
     */
    public static void applyReflectedPadding(ByteBuffer buffer) {
        final int band = (int)(SIZE * 0.15); // obere/untere 15%
        final int featherPx = 12;

        buffer.rewind();
        byte[] arr = new byte[SIZE * STRIDE];
        buffer.get(arr);

        int[] padded = new int[band * STRIDE];
        int[] scratch = new int[band * STRIDE];

        // --- Top-Band: mirror of rows [band, 2*band) into rows [0, band) ---
        mirrorRows(arr, band, band, padded);
        gaussianBlur7(padded, scratch, band);
        blendInt8Minimal(arr, 0, padded, band, featherPx);

        // --- Bottom-Band: mirror of rows [size-2*band, size-band) into rows [size-band, size) ---
        mirrorRows(arr, SIZE - 2 * band, band, padded);
        gaussianBlur7(padded, scratch, band);
        blendInt8Minimal(arr, SIZE - band, padded, band, featherPx);

        flipVertically(arr);
        buffer.rewind();
        buffer.put(arr);
        buffer.rewind();
    }

    /** Core.flip(axis 0) of rows [firstRow, firstRow + rows) into {@code out} */
    private static void mirrorRows(byte[] img, int firstRow, int rows, int[] out) {
        for (int r = 0; r < rows; r++) {
            int src = (firstRow + rows - 1 - r) * STRIDE;
            int dst = r * STRIDE;
            for (int i = 0; i < STRIDE; i++) {
                out[dst + i] = img[src + i] & 0xFF;
            }
        }
    }

    // OpenCV's default border, BORDER_REFLECT_101: -1 maps to 1, n maps to n - 2
    private static int reflect101(int i, int n) {
        if (n == 1) {
            return 0;
        }
        while (i < 0 || i >= n) {
            i = i < 0 ? -i : 2 * n - i - 2;
        }
        return i;
    }

    /**
     * Imgproc.GaussianBlur(7x7, sigma 0) on a 3-channel 8-bit image of {@code rows} x 256,
     * in place. Same integer math as OpenCV's bit-exact path: horizontal pass, vertical
     * pass, then round half up from 16 fractional bits.
     */
    private static void gaussianBlur7(int[] img, int[] scratch, int rows) {
        for (int y = 0; y < rows; y++) {
            int row = y * STRIDE;
            for (int x = 0; x < SIZE; x++) {
                for (int c = 0; c < CHANNELS; c++) {
                    int sum = 0;
                    for (int k = -GAUSS_RADIUS; k <= GAUSS_RADIUS; k++) {
                        int sx = reflect101(x + k, SIZE);
                        sum += GAUSS_7[k + GAUSS_RADIUS] * img[row + sx * CHANNELS + c];
                    }
                    scratch[row + x * CHANNELS + c] = sum;
                }
            }
        }
        for (int y = 0; y < rows; y++) {
            for (int i = 0; i < STRIDE; i++) {
                int sum = 0;
                for (int k = -GAUSS_RADIUS; k <= GAUSS_RADIUS; k++) {
                    int sy = reflect101(y + k, rows);
                    sum += GAUSS_7[k + GAUSS_RADIUS] * scratch[sy * STRIDE + i];
                }
                img[y * STRIDE + i] = (sum + (1 << 15)) >> 16;
            }
        }
    }

    /**
     * INT8 Alpha-Blend ohne Merge: dst = (alpha*padded + (255-alpha)*dst)/255
     * alpha linear von 0-255 über band Pixel
     */
    private static void blendInt8Minimal(byte[] img, int firstRow, int[] padded, int band, int featherPx) {
        for (int y = 0; y < band; y++) {
            int alpha = Math.min(255, (y * 255) / featherPx);
            int invAlpha = 255 - alpha;
            int dst = (firstRow + y) * STRIDE;
            int src = y * STRIDE;
            for (int i = 0; i < STRIDE; i++) {
                int val = (alpha * padded[src + i] + invAlpha * (img[dst + i] & 0xFF)) / 255;
                img[dst + i] = (byte) val;
            }
        }
    }

    /** Core.flip(axis 0) of the whole image, in place */
    private static void flipVertically(byte[] img) {
        byte[] tmp = new byte[STRIDE];
        for (int top = 0, bottom = SIZE - 1; top < bottom; top++, bottom--) {
            System.arraycopy(img, top * STRIDE, tmp, 0, STRIDE);
            System.arraycopy(img, bottom * STRIDE, img, top * STRIDE, STRIDE);
            System.arraycopy(tmp, 0, img, bottom * STRIDE, STRIDE);
        }
    }
}
