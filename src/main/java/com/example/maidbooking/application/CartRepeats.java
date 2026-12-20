package com.example.maidbooking.application;

import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/** Weekly repeats: how many weekly visits one booking can be, and what the checkout says about them. */
final class CartRepeats {

    /** How many weekly visits one booking can repeat for; the first is the "just once" choice. */
    static final List<Integer> CHOICES = List.of(1, 2, 4, 8);

    private CartRepeats() {
    }

    /** 1 to 8 weekly visits, from the choices; when booking ({@code strict}), anything else is a form error. */
    static int of(Integer asked, boolean strict) {
        if (asked == null) {
            return 1;
        }
        if (!CHOICES.contains(asked)) {
            if (strict) {
                throw ValidationException.field("repeat", Words.say("cart.repeat.invalid",
                        "choices", CHOICES.stream().map(String::valueOf).collect(Collectors.joining(", "))));
            }
            return 1;
        }
        return asked;
    }

    static CartService.RepeatView view(int visits, CartService.Mode mode, Instant start, Integer asked, ZoneId zone) {
        List<CartService.RepeatOption> options = CHOICES.stream()
                .map(n -> new CartService.RepeatOption(n, n == 1 ? Words.say("cart.repeat.once")
                        : Words.say("cart.repeat.weeks", "weeks", n)))
                .toList();
        if (visits > 1) {
            String day = start.atZone(zone).getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
            String time = Labels.time(start.atZone(zone).toLocalTime());
            return new CartService.RepeatView(visits, Words.say("cart.repeat.label", "day", day, "time", time,
                    "visits", visits), Words.say("cart.repeat.note"), options);
        }
        String note = asked != null && asked > 1 && (mode != CartService.Mode.SCHEDULED || start == null)
                ? Words.say("cart.repeat.needsTime") : null;
        return new CartService.RepeatView(1, Words.say("cart.repeat.once"), note, options);
    }
}
