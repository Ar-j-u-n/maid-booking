package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PhotoDeviceTest {

    @Test
    void theAppsWordForThePhoneIsKeptPlainAndShort() {
        assertThat(PhotoDevice.describe("samsung SM-S911B")).isEqualTo("samsung SM-S911B");
        assertThat(PhotoDevice.describe("iPhone15,2")).isEqualTo("iPhone15,2");
        assertThat(PhotoDevice.describe("Evil\r\nX-Injected: yes <script>")).isEqualTo("Evil X-Injected yes script");
        assertThat(PhotoDevice.describe("x".repeat(200))).hasSize(PhotoDevice.MAX_LENGTH);
    }

    @Test
    void noHeaderOrNothingUsableIsAnUnknownDevice() {
        assertThat(PhotoDevice.describe(null)).isEqualTo(PhotoDevice.UNKNOWN);
        assertThat(PhotoDevice.describe("   ")).isEqualTo(PhotoDevice.UNKNOWN);
        assertThat(PhotoDevice.describe("<<<>>>")).isEqualTo(PhotoDevice.UNKNOWN);
    }
}
