package com.example.maidbooking.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * How the server writes numbers for the apps to show as they are: money as {@code ₹47} or {@code ₹54.62} (Indian
 * digit grouping, {@code ₹1,25,000}), ratings as {@code 4.9 (74.4k)}, lengths as {@code 30 mins}, times as
 * {@code 9:30 am}, days as {@code Today}, {@code Tomorrow} or {@code Wed, 23 Dec}.
 */
public final class Labels {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH);

    private Labels() {
    }

    /** Whole rupees without decimals, otherwise to the paisa. */
    public static String rupees(BigDecimal amount) {
        BigDecimal value = amount.setScale(2, RoundingMode.HALF_UP);
        boolean negative = value.signum() < 0;
        value = value.abs();
        BigDecimal whole = value.setScale(0, RoundingMode.DOWN);
        String paise = value.subtract(whole).movePointRight(2).setScale(0, RoundingMode.HALF_UP).toPlainString();
        String text = "₹" + group(whole.toPlainString()) + (paise.equals("0") ? "" : "." + pad(paise));
        return negative ? "-" + text : text;
    }

    public static String rupees(int amount) {
        return rupees(BigDecimal.valueOf(amount));
    }

    /** {@code 4.8 (2.1k)}; without ratings, just the number. */
    public static String rating(double rating, int count) {
        String value = BigDecimal.valueOf(rating).setScale(1, RoundingMode.HALF_UP).toPlainString();
        return count <= 0 ? value : value + " (" + count(count) + ")";
    }

    /** 950, 2.1k, 74.4k, 1.2M. */
    public static String count(long count) {
        if (count < 1000) {
            return Long.toString(count);
        }
        if (count < 1_000_000) {
            return oneDecimal(count / 1000.0) + "k";
        }
        return oneDecimal(count / 1_000_000.0) + "M";
    }

    /**
     * What a customer reads out to support: {@code #C2C8593B}, the first 8 letters and digits of the booking's id
     * in capitals. The full id stays for the admin portal and the API.
     */
    public static String reference(String id) {
        String letters = id.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        return "#" + letters.substring(0, Math.min(8, letters.length()));
    }

    /** {@code 450 m} under a kilometre, else {@code 2.3 km}. */
    public static String distance(int meters) {
        if (meters < 1000) {
            return meters + " m";
        }
        return BigDecimal.valueOf(meters).movePointLeft(3).setScale(1, java.math.RoundingMode.HALF_UP).toPlainString()
                + " km";
    }

    /** {@code 30 mins}, {@code 60 mins}, {@code 1 min}. */
    public static String minutes(int minutes) {
        return minutes + (minutes == 1 ? " min" : " mins");
    }

    /** {@code 9:30 am}, {@code 12:00 pm}. */
    public static String time(LocalTime time) {
        int hour = time.getHour() % 12 == 0 ? 12 : time.getHour() % 12;
        return hour + ":" + String.format("%02d", time.getMinute()) + (time.getHour() < 12 ? " am" : " pm");
    }

    /** {@code 7 am}, or {@code 7:30 am} when not on the hour. */
    public static String hour(LocalTime time) {
        if (time.getMinute() != 0) {
            return time(time);
        }
        int hour = time.getHour() % 12 == 0 ? 12 : time.getHour() % 12;
        return hour + (time.getHour() < 12 ? " am" : " pm");
    }

    /** {@code Today}, {@code Tomorrow}, else {@code Wed, 23 Dec}. */
    public static String day(LocalDate date, LocalDate today) {
        if (date.equals(today)) {
            return "Today";
        }
        if (date.equals(today.plusDays(1))) {
            return "Tomorrow";
        }
        return DAY.format(date);
    }

    /** {@code 1 service}, {@code 3 services}. */
    public static String plural(long count, String one, String many) {
        return count + " " + (count == 1 ? one : many);
    }

    private static String oneDecimal(double value) {
        BigDecimal rounded = BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros();
        return rounded.scale() < 0 ? rounded.setScale(0).toPlainString() : rounded.toPlainString();
    }

    private static String pad(String paise) {
        return paise.length() == 1 ? "0" + paise : paise;
    }

    /** Indian grouping: the last three digits, then pairs. */
    private static String group(String digits) {
        if (digits.length() <= 3) {
            return digits;
        }
        String last = digits.substring(digits.length() - 3);
        String rest = digits.substring(0, digits.length() - 3);
        StringBuilder out = new StringBuilder();
        int first = rest.length() % 2;
        if (first > 0) {
            out.append(rest, 0, first);
        }
        for (int i = first; i < rest.length(); i += 2) {
            if (out.length() > 0) {
                out.append(',');
            }
            out.append(rest, i, i + 2);
        }
        return out + "," + last;
    }
}
