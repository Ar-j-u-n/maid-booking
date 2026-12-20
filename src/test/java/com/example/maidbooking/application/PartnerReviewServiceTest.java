package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.maidbooking.domain.partner.UpiId;
import com.example.maidbooking.domain.shared.ValidationException;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** An ID photo's type is read from its own first bytes; a UPI ID is checked and kept in lower case. */
class PartnerReviewServiceTest {

    private static byte[] startingWith(int size, int... magic) {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte) 1);
        for (int i = 0; i < magic.length; i++) {
            bytes[i] = (byte) magic[i];
        }
        return bytes;
    }

    @Test
    void onlyJpegAndPngPhotosAreTaken() {
        assertThat(PartnerReviewService.imageType(startingWith(200, 0xFF, 0xD8, 0xFF, 0xE0))).isEqualTo("image/jpeg");
        assertThat(PartnerReviewService.imageType(startingWith(200, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A)))
                .isEqualTo("image/png");
        // An HTML page, a PDF and a GIF named as photos are all refused.
        assertThatThrownBy(() -> PartnerReviewService.imageType(startingWith(200, '<', 'h', 't', 'm', 'l')))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> PartnerReviewService.imageType(startingWith(200, '%', 'P', 'D', 'F')))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> PartnerReviewService.imageType(startingWith(200, 'G', 'I', 'F', '8')))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> PartnerReviewService.imageType(null)).isInstanceOf(ValidationException.class);
    }

    @Test
    void upiIdsLookLikeNameAtBank() {
        assertThat(UpiId.clean("  Asha.K-1@OKBank ")).isEqualTo("asha.k-1@okbank");
        for (String bad : new String[] {"", "asha", "@okbank", "asha@", "asha@ok bank", "a@b", "asha@@okbank",
                "asha@1bank", "<script>@okbank"}) {
            assertThatThrownBy(() -> UpiId.clean(bad)).as(bad).isInstanceOf(ValidationException.class);
        }
    }
}
