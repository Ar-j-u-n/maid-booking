package com.example.maidbooking.domain.partner;

import com.example.maidbooking.domain.shared.ValidationException;
import java.util.Locale;
import java.util.regex.Pattern;

/** A UPI ID such as {@code asha.k@okbank}: a name, an @, and the bank's handle. Kept in lower case. */
public final class UpiId {

    private static final Pattern FORMAT = Pattern.compile("[a-z0-9][a-z0-9._-]{1,63}@[a-z][a-z0-9]{1,31}");

    private UpiId() {
    }

    /** The UPI ID cleaned up (trimmed, lower case), or a field error on {@code upiId}. */
    public static String clean(String input) {
        String value = input == null ? "" : input.strip().toLowerCase(Locale.ROOT);
        if (!FORMAT.matcher(value).matches()) {
            throw ValidationException.field("upiId", "Enter a UPI ID like name@bank");
        }
        return value;
    }
}
