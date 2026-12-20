package com.example.maidbooking.domain.shared;

/** Indian mobile numbers, stored as their bare 10 digits. */
public final class MobileNumbers {

    private MobileNumbers() {
    }

    /**
     * Accepts "9876543210", "98765 43210", "098765-43210" or "+91 98765 43210"; Indian mobiles start with
     * 6, 7, 8 or 9.
     *
     * @param field named in the error message, e.g. "customer.mobile"
     * @return the 10 digits
     */
    public static String normalize(String input, String field) {
        String raw = input == null ? "" : input.trim();
        if (!raw.matches("[0-9 +\\-]*")) {
            throw invalid(field);
        }
        String digits = raw.replaceAll("\\D", "");
        if (raw.startsWith("+91") && digits.length() == 12) {
            digits = digits.substring(2);
        } else if (digits.length() == 11 && digits.startsWith("0")) {
            digits = digits.substring(1);
        }
        if (!digits.matches("[6-9][0-9]{9}")) {
            throw invalid(field);
        }
        return digits;
    }

    private static ValidationException invalid(String field) {
        return new ValidationException(field + " must be a 10-digit Indian mobile number");
    }
}
