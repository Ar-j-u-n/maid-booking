package com.example.maidbooking.application;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The sentences the server writes for customers, from the customer word list
 * ({@code content/copy/customer.en.json}, the same file the app reads its own words from), so they can be changed or
 * translated in one place. A value names its blanks in braces, e.g. {@code "Pick a time at least {minutes} minutes
 * from now"}; {@link #say} fills them by name.
 *
 * <p>A key that isn't in the file, or a blank left unfilled, is a bug: it throws rather than show a customer a key.
 * {@code WordsTest} checks every key the code uses exists.
 */
public final class Words {

    /** Where the words are, on the classpath. */
    public static final String RESOURCE = "content/copy/customer.en.json";

    private static final Pattern BLANK = Pattern.compile("\\{([a-zA-Z]+)}");

    private Words() {
    }

    /**
     * The sentence for {@code key}, with each blank filled: {@code values} are name, value pairs, e.g.
     * {@code say("cart.start.lead", "minutes", 30)}.
     */
    public static String say(String key, Object... values) {
        String text = Holder.WORDS.get(key);
        if (text == null) {
            throw new IllegalStateException("No customer word for " + key + " in " + RESOURCE);
        }
        if (values.length % 2 != 0) {
            throw new IllegalArgumentException("Blanks for " + key + " must come as name, value pairs");
        }
        Map<String, String> fill = new LinkedHashMap<>();
        for (int i = 0; i < values.length; i += 2) {
            fill.put(String.valueOf(values[i]), String.valueOf(values[i + 1]));
        }
        Matcher blank = BLANK.matcher(text);
        StringBuilder out = new StringBuilder();
        while (blank.find()) {
            String value = fill.get(blank.group(1));
            if (value == null) {
                throw new IllegalStateException("No value for {" + blank.group(1) + "} in " + key);
            }
            blank.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        blank.appendTail(out);
        return out.toString();
    }

    /** Whether the word list has {@code key}. */
    public static boolean has(String key) {
        return Holder.WORDS.containsKey(key);
    }

    /** Read once, on first use. */
    private static final class Holder {
        static final Map<String, String> WORDS = read();

        private static Map<String, String> read() {
            try (InputStream in = Words.class.getClassLoader().getResourceAsStream(RESOURCE)) {
                if (in == null) {
                    throw new IllegalStateException("Missing " + RESOURCE);
                }
                Map<String, Object> raw = new ObjectMapper().readValue(in, new TypeReference<LinkedHashMap<String, Object>>() { });
                Map<String, String> words = new LinkedHashMap<>();
                raw.forEach((key, value) -> {
                    if (value instanceof String text) {
                        words.put(key, text);
                    }
                });
                return Collections.unmodifiableMap(words);
            } catch (IOException e) {
                throw new IllegalStateException("Could not read " + RESOURCE + ": " + e.getMessage(), e);
            }
        }
    }
}
