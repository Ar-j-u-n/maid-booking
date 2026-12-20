package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** The customer words the server says: every key it uses is in the word list, and blanks are filled by name. */
class WordsTest {

    private static final Path SOURCES = Path.of("src/main/java");

    /** {@code Words.say("key"} */
    private static final Pattern ONE_KEY = Pattern.compile("^\\s*\"([\\w.]+)\"");

    /** {@code Words.say(condition ? "key" : "other"} */
    private static final Pattern EITHER_KEY = Pattern.compile("^[^\";]*\\?\\s*\"([\\w.]+)\"\\s*:\\s*\"([\\w.]+)\"");

    @Test
    void everyKeyTheServerUsesIsInTheWordList() throws IOException {
        TreeSet<String> keys = new TreeSet<>();
        List<String> unreadable = new ArrayList<>();
        try (Stream<Path> files = Files.walk(SOURCES)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String source = Files.readString(file);
                int at = source.indexOf("Words.say(");
                while (at >= 0) {
                    String after = source.substring(at + "Words.say(".length());
                    Matcher one = ONE_KEY.matcher(after);
                    Matcher either = EITHER_KEY.matcher(after);
                    if (one.find()) {
                        keys.add(one.group(1));
                    } else if (either.find()) {
                        keys.add(either.group(1));
                        keys.add(either.group(2));
                    } else {
                        // A key built at run time can't be checked here: name it in the code instead.
                        unreadable.add(SOURCES.relativize(file) + ": " + after.lines().findFirst().orElse(""));
                    }
                    at = source.indexOf("Words.say(", at + 1);
                }
            }
        }

        assertThat(unreadable).as("Words.say calls whose key isn't written out").isEmpty();
        assertThat(keys).as("keys the server uses").hasSizeGreaterThan(200);
        assertThat(keys.stream().filter(key -> !Words.has(key)).toList())
                .as("keys missing from " + Words.RESOURCE).isEmpty();
    }

    @Test
    void blanksAreFilledByName() {
        assertThat(Words.say("cart.start.lead", "minutes", 30)).contains("30").doesNotContain("{");
        assertThat(Words.say("booking.display.title.more", "name", "Kitchen cleaning", "count", 2))
                .isEqualTo("Kitchen cleaning + 2 more");
        assertThat(Words.say("payment.declined", "reason", "Card $1 \\ declined"))
                .isEqualTo("Payment declined: Card $1 \\ declined");
    }

    @Test
    void aMissingKeyOrBlankIsABugNotAWord() {
        assertThatThrownBy(() -> Words.say("no.such.key")).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no.such.key");
        assertThatThrownBy(() -> Words.say("booking.display.title.more", "name", "Kitchen cleaning"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("{count}");
        assertThatThrownBy(() -> Words.say("cart.start.lead", "minutes"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
