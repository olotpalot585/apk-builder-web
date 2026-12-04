package com.apkbuilder.web;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import javax.imageio.ImageIO;

/**
 * User-এর আপলোড করা ছবি (PNG/JPG) পড়ে launcher icon ও splash image-এ scale করে।
 * Server-side JDK-র বিল্ট-ইন ImageIO ব্যবহার হয় — কোনো লাইব্রেরি লাগে না।
 */
public final class IconScaler {
    private IconScaler() { }

    /** ছবির bytes → BufferedImage; পড়া না গেলে বাংলা error। */
    public static BufferedImage read(byte[] image) {
        if (image == null || image.length < 8) {
            throw new IllegalArgumentException("Image is too small or corrupted");
        }
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(image));
            if (img == null) throw new IllegalArgumentException("Could not read the image — please upload a PNG or JPG file");
            return img;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Could not read the image: " + e.getMessage());
        }
    }

    /** বর্গাকার center-crop করে icon size-এ scale করে PNG দেয়। */
    public static byte[] scalePng(BufferedImage src, int size) {
        int w = src.getWidth(), h = src.getHeight();
        int m = Math.min(w, h);
        BufferedImage sq = src.getSubimage((w - m) / 2, (h - m) / 2, m, m);
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.drawImage(sq, 0, 0, size, size, null);
        g.dispose();
        return encodePng(out);
    }

    /** aspect ratio রেখে সর্বোচ্চ max px-এ scale (ছোট হলে বড় করে না)। */
    public static byte[] scaleMax(BufferedImage src, int max) {
        int w = src.getWidth(), h = src.getHeight();
        double s = Math.min(1.0, Math.min((double) max / w, (double) max / h));
        int nw = Math.max(1, (int) Math.round(w * s));
        int nh = Math.max(1, (int) Math.round(h * s));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(src, 0, 0, nw, nh, null);
        g.dispose();
        return encodePng(out);
    }

    private static byte[] encodePng(BufferedImage img) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!ImageIO.write(img, "png", out)) {
                throw new IllegalArgumentException("Failed to convert the image to PNG");
            }
            return out.toByteArray();
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("Failed to convert the image to PNG: " + e.getMessage());
        }
    }
}
