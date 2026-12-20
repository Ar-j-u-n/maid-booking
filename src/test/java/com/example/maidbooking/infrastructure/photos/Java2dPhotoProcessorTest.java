package com.example.maidbooking.infrastructure.photos;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.application.ImageBytes;
import com.example.maidbooking.application.port.PhotoProcessor;
import com.example.maidbooking.domain.shared.ValidationException;
import com.example.maidbooking.support.TestPhotos;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class Java2dPhotoProcessorTest {

    private static final List<String> LINES = List.of("Before photo 11/01/2027 9:40 AM IST",
            "12.97190, 77.64120 ±12 m near Indiranagar, Bengaluru", "TestMaker Phone 1 for Asha (pro-asha), booking #AB12");

    private final Java2dPhotoProcessor processor = new Java2dPhotoProcessor();

    @Test
    void theStampDarkensABandAlongTheBottomAndLeavesTheSizeAndTheTopAlone() {
        byte[] input = TestPhotos.jpeg(800, 600, Color.WHITE);

        PhotoProcessor.Processed out = processor.stamp(input, LINES, 2560);

        assertThat(out.width()).isEqualTo(800);
        assertThat(out.height()).isEqualTo(600);
        assertThat(ImageBytes.typeOf(out.jpeg())).isEqualTo(ImageBytes.JPEG);
        BufferedImage before = TestPhotos.read(input);
        BufferedImage after = TestPhotos.read(out.jpeg());
        assertThat(after.getWidth()).isEqualTo(800);
        assertThat(after.getHeight()).isEqualTo(600);
        // The bottom left corner sits in the band (no text there): white has gone dark.
        assertThat(brightness(before.getRGB(2, 597))).isGreaterThan(240);
        assertThat(brightness(after.getRGB(2, 597))).isLessThan(140);
        // The top of the picture is as it was, give or take JPEG.
        assertThat(Math.abs(brightness(after.getRGB(400, 50)) - brightness(before.getRGB(400, 50)))).isLessThan(8);
    }

    @Test
    void whatThePhoneWroteInTheFileNeverComesOut() {
        byte[] input = TestPhotos.withMetadata(TestPhotos.jpeg(640, 480, Color.GRAY));
        assertThat(new String(input, StandardCharsets.ISO_8859_1)).contains(TestPhotos.SECRET);

        byte[] out = processor.stamp(input, LINES, 2560).jpeg();

        String text = new String(out, StandardCharsets.ISO_8859_1);
        assertThat(text).doesNotContain(TestPhotos.SECRET).doesNotContain("Exif");
    }

    @Test
    void aLargePictureIsShrunkToTheLongestSideAndAPngBecomesAJpeg() {
        PhotoProcessor.Processed big = processor.stamp(TestPhotos.jpeg(2000, 1000, Color.WHITE), LINES, 1000);
        assertThat(big.width()).isEqualTo(1000);
        assertThat(big.height()).isEqualTo(500);

        PhotoProcessor.Processed png = processor.stamp(TestPhotos.png(400, 300), LINES, 2560);
        assertThat(ImageBytes.typeOf(png.jpeg())).isEqualTo(ImageBytes.JPEG);
        assertThat(png.width()).isEqualTo(400);
    }

    @Test
    void bytesThatAreNoPictureAreRefusedOnThePhotoField() {
        byte[] notAPicture = new byte[500];
        notAPicture[0] = (byte) 0xFF;
        notAPicture[1] = (byte) 0xD8;
        notAPicture[2] = (byte) 0xFF;

        assertThatThrownBy(() -> processor.stamp(notAPicture, LINES, 2560))
                .isInstanceOfSatisfying(ValidationException.class,
                        e -> assertThat(e.fieldErrors()).containsKey("photo"));
    }

    private static int brightness(int rgb) {
        return (((rgb >> 16) & 0xFF) + ((rgb >> 8) & 0xFF) + (rgb & 0xFF)) / 3;
    }
}
