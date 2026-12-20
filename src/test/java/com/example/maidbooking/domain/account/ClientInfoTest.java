package com.example.maidbooking.domain.account;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** What an app says about itself is cleaned before anything logs, stores or shows it. */
class ClientInfoTest {

    private static final String INSTALL = "0b5c3b1e-7a52-4c8e-9f0a-2d6e8c4b1a37";

    @Test
    void anHonestAppIsReadAsItSaid() {
        ClientInfo info = ClientInfo.of("Partner", "1.2.0", "12", "Android", "15", "samsung SM-S911B", "en-IN",
                "Asia/Kolkata", INSTALL.toUpperCase());

        assertThat(info).isEqualTo(new ClientInfo("partner", "1.2.0", 12, "android", "15", "samsung SM-S911B",
                "en-IN", "Asia/Kolkata", INSTALL));
        assertThat(info.isKnown()).isTrue();
    }

    @Test
    void lineBreaksControlCharactersAndMarkupCannotReachALogLine() {
        ClientInfo info = ClientInfo.of("customer", "1.0\r\nERROR forged line", "1", "ios", "18.2\u0000",
                "<script>alert(1)</script> iPhone", "en-IN\t", "Asia/Kolkata\u202e", INSTALL);

        assertThat(info.version()).isEqualTo("1.0ERROR forged line");
        assertThat(info.os()).isEqualTo("18.2");
        assertThat(info.device()).isEqualTo("scriptalert(1)/script iPhone");
        assertThat(info.locale()).isEqualTo("en-IN");
        assertThat(info.timeZone()).isEqualTo("Asia/Kolkata");
    }

    @Test
    void longValuesAreCutAndOnlyAUuidIsAnInstallId() {
        ClientInfo info = ClientInfo.of("customer", "9".repeat(500), "1", "android", null, "x ".repeat(100), null,
                null, INSTALL);
        assertThat(info.version()).hasSize(ClientInfo.MAX_LENGTH);
        assertThat(info.device().length()).isLessThanOrEqualTo(ClientInfo.MAX_LENGTH);

        for (String bad : new String[] {"not-a-uuid", "358240051111110", INSTALL + "' or 1=1", ""}) {
            assertThat(ClientInfo.of("customer", "1.0", "1", "android", null, null, null, null, bad))
                    .as(bad).isEqualTo(ClientInfo.UNKNOWN);
        }
    }

    @Test
    void aBuildIsAPlainNumberOrNothing() {
        for (String bad : new String[] {"-1", "1e9", "12a", "99999999999", " "}) {
            assertThat(ClientInfo.of("customer", "1.0", bad, "android", null, null, null, null, INSTALL).build())
                    .as(bad).isNull();
        }
    }

    @Test
    void aRequestThatSaysNothingIsUnknown() {
        assertThat(ClientInfo.of(null, null, null, null, null, null, null, null, null)).isEqualTo(ClientInfo.UNKNOWN);
        assertThat(ClientInfo.of("customer", "1.0", "1", "android", "15", null, null, null, null).isKnown())
                .isFalse();
        assertThat(ClientInfo.UNKNOWN.isKnown()).isFalse();
    }
}
