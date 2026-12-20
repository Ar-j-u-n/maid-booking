package com.example.maidbooking.infrastructure.photos;

import com.example.maidbooking.application.port.PhotoProcessor;
import com.example.maidbooking.domain.shared.ValidationException;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Iterator;
import java.util.List;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;

/**
 * {@link PhotoProcessor} with the JDK's own imaging (ImageIO and Java 2D): no native library, no new dependency. The
 * size in pixels is read before anything is decoded, so a small file that claims a huge picture is refused without
 * filling memory. The picture is drawn onto a fresh RGB canvas (a PNG's transparency becomes white), the stamp goes in
 * a dark translucent band along the bottom with white text sized to the picture, and the result is written as a new
 * JPEG with no metadata at all.
 *
 * <p>Runs headless (Spring Boot sets {@code java.awt.headless}); a server image needs a font package (fontconfig and,
 * say, DejaVu fonts) for the text.
 */
public final class Java2dPhotoProcessor implements PhotoProcessor {

    /** Larger than any phone camera, and small enough to decode safely: 50 megapixels, 12,000 on a side. */
    static final long MAX_PIXELS = 50_000_000L;
    static final int MAX_DECODED_SIDE = 12_000;
    private static final float QUALITY = 0.85f;
    private static final Color BAND = new Color(0, 0, 0, 150);

    @Override
    public Processed stamp(byte[] picture, List<String> lines, int maxSide) {
        BufferedImage canvas = fitted(decode(picture), maxSide);
        drawStamp(canvas, lines);
        return new Processed(jpeg(canvas), canvas.getWidth(), canvas.getHeight());
    }

    private static BufferedImage decode(byte[] bytes) {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = input == null ? null : ImageIO.getImageReaders(input);
            if (readers == null || !readers.hasNext()) {
                throw unreadable();
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true); // ignore metadata: none of it is kept
                long width = reader.getWidth(0);
                long height = reader.getHeight(0);
                if (width < 1 || height < 1 || width > MAX_DECODED_SIDE || height > MAX_DECODED_SIDE
                        || width * height > MAX_PIXELS) {
                    throw ValidationException.field("photo", "This photo is too large. Take it again with the app");
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof ValidationException refused) {
                throw refused;
            }
            throw unreadable();
        }
    }

    private static ValidationException unreadable() {
        return ValidationException.field("photo", "This photo can't be read. Take it again");
    }

    /** The picture on an RGB canvas, shrunk to {@code maxSide} on its longest side when it is larger. */
    private static BufferedImage fitted(BufferedImage source, int maxSide) {
        double scale = Math.min(1.0, (double) maxSide / Math.max(source.getWidth(), source.getHeight()));
        int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
        BufferedImage canvas = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, width, height);
            g.drawImage(source, 0, 0, width, height, null);
        } finally {
            g.dispose();
        }
        return canvas;
    }

    /** The lines in white on a dark band along the bottom; the text is as large as fits the width, within limits. */
    private static void drawStamp(BufferedImage canvas, List<String> lines) {
        int width = canvas.getWidth();
        int height = canvas.getHeight();
        Graphics2D g = canvas.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int padding = Math.max(4, width / 60);
            int size = Math.max(10, Math.min(width / 32, height / 18));
            Font font = new Font(Font.SANS_SERIF, Font.PLAIN, size);
            FontMetrics metrics = g.getFontMetrics(font);
            while (size > 8 && widest(metrics, lines) > width - 2 * padding) {
                size--;
                font = font.deriveFont((float) size);
                metrics = g.getFontMetrics(font);
            }
            int lineHeight = metrics.getHeight();
            int bandHeight = Math.min(height, lines.size() * lineHeight + 2 * padding);
            int top = height - bandHeight;
            g.setColor(BAND);
            g.fillRect(0, top, width, bandHeight);
            g.setFont(font);
            g.setColor(Color.WHITE);
            int baseline = top + padding + metrics.getAscent();
            for (String line : lines) {
                g.drawString(line, padding, baseline);
                baseline += lineHeight;
            }
        } finally {
            g.dispose();
        }
    }

    private static int widest(FontMetrics metrics, List<String> lines) {
        return lines.stream().mapToInt(metrics::stringWidth).max().orElse(0);
    }

    private static byte[] jpeg(BufferedImage canvas) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ImageOutputStream output = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(output);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITY);
            writer.write(null, new IIOImage(canvas, null, null), param);
        } catch (IOException e) {
            throw new UncheckedIOException("Can't write the photo", e);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }
}
