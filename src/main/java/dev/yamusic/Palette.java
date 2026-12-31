package dev.yamusic;

import java.awt.Color;

record Palette(int primary, int secondary, int highlight) {
    static final Palette SILVER = new Palette(-7827298, -10326662, -1643019);
    static final Palette DEFAULT = new Palette(-8942937, -8819306, -2758657);
    private static final int N = 36;

    static Palette from(int[] nArray) {
        int n;
        int n2;
        double[] dArray = new double[36];
        double[] dArray2 = new double[36];
        float[] fArray = new float[3];
        int n3 = 0;
        int[] nArray2 = nArray;
        int n4 = nArray2.length;
        for (n2 = 0; n2 < n4; ++n2) {
            n = nArray2[n2];
            if (n >>> 24 < 128) continue;
            ++n3;
            Color.RGBtoHSB(n >> 16 & 0xFF, n >> 8 & 0xFF, n & 0xFF, fArray);
            if ((double)fArray[1] < 0.105 || (double)fArray[2] < 0.075) continue;
            double d = (double)fArray[1] * Math.sqrt(fArray[2]) * (double)fArray[2];
            double d2 = fArray[0] * 36.0f;
            int n5 = (int)d2;
            for (int i = n5 - 2; i <= n5 + 3; ++i) {
                int n6 = Math.floorMod(i, 36);
                double d3 = d * Math.max(0.0, 1.0 - Math.abs((double)i - d2) / 2.65);
                int n7 = n6;
                dArray[n7] = dArray[n7] + d3;
                int n8 = n6;
                dArray2[n8] = dArray2[n8] + d3 * (double)fArray[1];
            }
        }
        int n9 = 0;
        for (n4 = 1; n4 < 36; ++n4) {
            if (!(dArray[n4] > dArray[n9])) continue;
            n9 = n4;
        }
        if (dArray[n9] < Math.max(1.0, (double)n3 * 0.008)) {
            return SILVER;
        }
        n4 = -1;
        for (n2 = 0; n2 < 36; ++n2) {
            n = Math.min(Math.abs(n2 - n9), 36 - Math.abs(n2 - n9));
            if (n < 4 || !(dArray[n2] > dArray[n9] * 0.22) || n4 >= 0 && !(dArray[n2] > dArray[n4])) continue;
            n4 = n2;
        }
        float f = (float)n9 / 36.0f;
        float f2 = (float)Math.min(0.86, 0.11 + 0.94 * dArray2[n9] / dArray[n9]);
        float f3 = n4 < 0 ? f : (float)n4 / 36.0f;
        return new Palette(Color.HSBtoRGB(f, f2, 0.86f), Color.HSBtoRGB(f3, f2 * 0.91f, 0.74f), Color.HSBtoRGB(f, f2 * 0.49f, 1.0f));
    }

    static int mix(int n, int n2, double d) {
        int n3 = -16777216;
        for (int i = 0; i <= 16; i += 8) {
            int n4 = n >> i & 0xFF;
            int n5 = n2 >> i & 0xFF;
            n3 |= (int)Math.round((double)n4 + (double)(n5 - n4) * d) << i;
        }
        return n3;
    }

    Palette blend(Palette palette, double d) {
        if (d >= 1.0) {
            return palette;
        }
        if (d <= 0.0) {
            return this;
        }
        d = d * d * (3.0 - 2.0 * d);
        return new Palette(Palette.mix(this.primary, palette.primary, d), Palette.mix(this.secondary, palette.secondary, d), Palette.mix(this.highlight, palette.highlight, d));
    }
}

