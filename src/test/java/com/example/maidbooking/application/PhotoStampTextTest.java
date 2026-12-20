package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.domain.photo.PhotoKind;
import com.example.maidbooking.domain.photo.PhotoStamp;
import com.example.maidbooking.support.Fixtures;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class PhotoStampTextTest {

    private static final Instant AT = Fixtures.ist("2027-01-11T09:42");

    @Test
    void sayWhatWhenWhereAndOnWhichPhoneInIndianTime() {
        PhotoStamp stamp = new PhotoStamp(AT, 12.9719, 77.6412, 12.4, false, 40, false, "TestMaker Phone 1");

        List<String> lines = PhotoStampText.lines(PhotoKind.BEFORE, stamp, "Indiranagar, Bengaluru",
                "Asha Rao (pro-asha)", "#AB12CD34", Fixtures.IST);

        assertThat(lines).containsExactly(
                "Before photo 11/01/2027 9:42 AM IST",
                "12.97190, 77.64120 ±12 m near Indiranagar, Bengaluru",
                "TestMaker Phone 1 for Asha Rao (pro-asha), booking #AB12CD34");
    }

    @Test
    void aSimulatedOrFarReadingIsMarkedAndNoReadingSaysSo() {
        PhotoStamp flagged = new PhotoStamp(AT, 12.9352, 77.6245, null, true, 4520, true, PhotoDevice.UNKNOWN);
        PhotoStamp blind = new PhotoStamp(AT, null, null, null, false, null, false, PhotoDevice.UNKNOWN);

        assertThat(PhotoStampText.lines(PhotoKind.AFTER, flagged, null, "Asha (pro-asha)", "#AB", Fixtures.IST).get(1))
                .isEqualTo("12.93520, 77.62450 (simulated location) (4.5 km from the address)");
        assertThat(PhotoStampText.lines(PhotoKind.AFTER, blind, "Baner, Pune", "Asha (pro-asha)", "#AB", Fixtures.IST))
                .first().asString().startsWith("After photo ");
        assertThat(PhotoStampText.lines(PhotoKind.AFTER, blind, "Baner, Pune", "Asha (pro-asha)", "#AB", Fixtures.IST)
                .get(1)).isEqualTo("Location not shared near Baner, Pune");
    }

    @Test
    void theAreaComesFromTheAddressLineWithoutTheHouseStreetLandmarkOrPincode() {
        assertThat(PhotoStampText.areaOf("Flat 3, 7 Test Road, Adyar, Chennai (near the park) 600020"))
                .isEqualTo("Adyar, Chennai");
        assertThat(PhotoStampText.areaOf("Flat 2, Test Road")).isEqualTo("Test Road");
        assertThat(PhotoStampText.areaOf(null)).isNull();
    }
}
