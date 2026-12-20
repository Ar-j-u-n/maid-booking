package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.support.Fixtures;
import com.example.maidbooking.support.MutableClock;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class PhotoLinksTest {

    private static final Pattern LINK = Pattern.compile("/api/v1/visit-photos/(.+)\\?expires=(\\d+)&signature=(.+)");
    private static final String SECRET = "test-secret-for-photo-links-0123456789";

    private final MutableClock clock = new MutableClock(Fixtures.NOW);
    private final PhotoLinks links = new PhotoLinks(SECRET, Duration.ofMinutes(10), clock);

    private static Matcher parts(String link) {
        Matcher m = LINK.matcher(link);
        assertThat(m.matches()).as(link).isTrue();
        return m;
    }

    @Test
    void aLinkOpensItsOwnPhotoUntilItRunsOut() {
        Matcher link = parts(links.link("photo-1"));
        long expires = Long.parseLong(link.group(2));
        String signature = link.group(3);

        assertThat(links.valid("photo-1", expires, signature)).isTrue();
        assertThat(links.valid("photo-2", expires, signature)).as("another photo").isFalse();
        assertThat(links.valid("photo-1", expires + 600, signature)).as("a later expiry").isFalse();
        assertThat(links.valid("photo-1", expires, signature.substring(1) + "A")).as("a changed signature").isFalse();

        clock.advance(Duration.ofMinutes(20));
        assertThat(links.valid("photo-1", expires, signature)).as("twenty minutes on").isFalse();
    }

    @Test
    void linksStayTheSameWithinAWindowSoImageCachesWork() {
        String first = links.link("photo-1");
        clock.advance(Duration.ofSeconds(1));
        assertThat(links.link("photo-1")).isEqualTo(first);
        long expires = Long.parseLong(parts(first).group(2));
        long now = clock.instant().getEpochSecond();
        assertThat(expires - now).isBetween(600L, 1200L);
    }

    @Test
    void anotherSecretMakesOtherLinks() {
        Matcher link = parts(links.link("photo-1"));
        PhotoLinks other = new PhotoLinks(SECRET + "x", Duration.ofMinutes(10), clock);

        assertThat(other.valid("photo-1", Long.parseLong(link.group(2)), link.group(3))).isFalse();
    }
}
