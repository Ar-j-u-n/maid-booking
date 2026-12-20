package com.example.maidbooking.support;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import javax.imageio.ImageIO;

/** Small pictures for the visit photo tests, drawn here: no files, no real people or homes. */
public final class TestPhotos {

    /** What {@link #withMetadata} hides in a photo, to check it never comes out again. */
    public static final String SECRET = "GPS 12.9716N 77.5946E owner Test Phone";

    private TestPhotos() {
    }

    /** A JPEG of {@code width} × {@code height}: the top half light, the bottom half {@code bottom}. */
    public static byte[] jpeg(int width, int height, Color bottom) {
        return encode(picture(width, height, bottom, BufferedImage.TYPE_INT_RGB), "jpeg");
    }

    /** A PNG with transparency, which a JPEG can't keep. */
    public static byte[] png(int width, int height) {
        return encode(picture(width, height, new Color(0, 0, 255, 80), BufferedImage.TYPE_INT_ARGB), "png");
    }

    /** {@code jpeg} with an EXIF block (as a phone writes its location and model) right after the start marker. */
    public static byte[] withMetadata(byte[] jpeg) {
        byte[] text = ("Exif\0\0" + SECRET).getBytes(StandardCharsets.ISO_8859_1);
        int length = text.length + 2;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2); // SOI
        out.write(0xFF);
        out.write(0xE1); // APP1
        out.write(length >> 8);
        out.write(length & 0xFF);
        out.write(text, 0, text.length);
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    public static BufferedImage read(byte[] bytes) {
        try {
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static BufferedImage picture(int width, int height, Color bottom, int type) {
        BufferedImage image = new BufferedImage(width, height, type);
        Graphics2D g = image.createGraphics();
        g.setColor(new Color(235, 235, 235));
        g.fillRect(0, 0, width, height / 2);
        g.setColor(bottom);
        g.fillRect(0, height / 2, width, height - height / 2);
        g.dispose();
        return image;
    }

    private static byte[] encode(BufferedImage image, String format) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, format, out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
