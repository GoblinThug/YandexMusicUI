package dev.yamusic;

import dev.yamusic.Palette;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Iterator;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;

final class CoverArt {
    static final int SIZE = 128;
    static final int MAX_BYTES = 0x800000;
    private final int[] argb;
    final Palette palette;

    private CoverArt(int[] nArray) {
        this.argb = nArray;
        this.palette = Palette.from(nArray);
    }

    int pixel(int n, int n2) {
        return this.argb[n2 * 128 + n];
    }

    boolean same(CoverArt coverArt) {
        return coverArt != null && Arrays.equals(this.argb, coverArt.argb);
    }

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    static CoverArt decode(byte[] byArray) throws IOException {
        if (byArray.length == 0 || byArray.length > 0x800000) {
            return null;
        }
        try (MemoryCacheImageInputStream memoryCacheImageInputStream = new MemoryCacheImageInputStream(new ByteArrayInputStream(byArray));){
            int n;
            int n2;
            ImageReader imageReader;
            block16: {
                Iterator<ImageReader> iterator = ImageIO.getImageReaders(memoryCacheImageInputStream);
                if (!iterator.hasNext()) {
                    CoverArt coverArt = null;
                    return coverArt;
                }
                imageReader = iterator.next();
                try {
                    imageReader.setInput(memoryCacheImageInputStream, true, true);
                    n2 = imageReader.getWidth(0);
                    n = imageReader.getHeight(0);
                    if (n2 >= 1 && n >= 1 && n2 <= 8192 && n <= 8192 && (long)n2 * (long)n <= 32000000L) break block16;
                    CoverArt coverArt = null;
                    imageReader.dispose();
                    return coverArt;
                }
                catch (Throwable throwable) {
                    imageReader.dispose();
                    throw throwable;
                }
            }
            int n3 = Math.max(1, Math.max(n2, n) / 256);
            ImageReadParam imageReadParam = imageReader.getDefaultReadParam();
            imageReadParam.setSourceSubsampling(n3, n3, 0, 0);
            BufferedImage bufferedImage = imageReader.read(0, imageReadParam);
            BufferedImage bufferedImage2 = new BufferedImage(128, 128, 2);
            Graphics2D graphics2D = bufferedImage2.createGraphics();
            try {
                graphics2D.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                double d = 128.0 / (double)Math.max(bufferedImage.getWidth(), bufferedImage.getHeight());
                int n4 = Math.max(1, (int)Math.round(d * (double)bufferedImage.getWidth()));
                int n5 = Math.max(1, (int)Math.round(d * (double)bufferedImage.getHeight()));
                graphics2D.drawImage(bufferedImage, (128 - n4) / 2, (128 - n5) / 2, n4, n5, null);
            }
            finally {
                graphics2D.dispose();
                bufferedImage.flush();
            }
            CoverArt coverArt = new CoverArt(bufferedImage2.getRGB(0, 0, 128, 128, null, 0, 128));
            imageReader.dispose();
            return coverArt;
        }
    }
}

