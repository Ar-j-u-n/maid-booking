package com.example.maidbooking.application;

import com.example.maidbooking.domain.shared.ValidationException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;

/**
 * The rules for changing a booking after it is made. Set in {@code booking-changes.*}; not yet in the versioned
 * rule set (see NOTES: moving them there lets admins edit them).
 *
 * @param rescheduleNoticeMinutes a visit can be moved until this long before it starts
 * @param maxReschedules          how many times one visit can be moved
 * @param onTheWayFromMinutes     how long before the start the professional can say they're on their way
 * @param extensionMinutes        the lengths a customer can add to a visit under way
 * @param extensionPricePerHalfHour what 30 more minutes cost before GST, in rupees
 * @param extensionAnswerMinutes  how long the professional has to answer before the request lapses (refunded)
 * @param maxExtraMinutes         the most time one visit can gain
 * @param choiceDays              how long a customer has to choose after a visit we couldn't serve; then it's refunded
 * @param creditBonusPercent      the bonus on choosing Money credits instead of a refund
 */
public record BookingChangeRules(int rescheduleNoticeMinutes, int maxReschedules, int onTheWayFromMinutes,
                                 List<Integer> extensionMinutes, BigDecimal extensionPricePerHalfHour,
                                 int extensionAnswerMinutes, int maxExtraMinutes, int choiceDays,
                                 int creditBonusPercent) {

    public BookingChangeRules {
        extensionMinutes = extensionMinutes == null ? List.of(30, 60) : List.copyOf(extensionMinutes);
        if (rescheduleNoticeMinutes < 0 || maxReschedules < 0 || onTheWayFromMinutes < 0 || extensionAnswerMinutes < 1
                || maxExtraMinutes < 0 || choiceDays < 1 || creditBonusPercent < 0 || creditBonusPercent > 50) {
            throw new ValidationException("Booking change rules are out of range");
        }
        if (extensionMinutes.stream().anyMatch(m -> m <= 0 || m % 30 != 0)) {
            throw new ValidationException("Extensions are whole half hours");
        }
        if (extensionPricePerHalfHour == null || extensionPricePerHalfHour.signum() < 0) {
            throw new ValidationException("The extension price can't be negative");
        }
    }

    /** The defaults: move until 2 h before, twice; on the way from 3 h before; 30 or 60 more minutes at ₹99 a half hour. */
    public static BookingChangeRules standard() {
        return new BookingChangeRules(120, 2, 180, List.of(30, 60), BigDecimal.valueOf(99), 10, 120, 3, 10);
    }

    public Duration rescheduleNotice() {
        return Duration.ofMinutes(rescheduleNoticeMinutes);
    }

    public Duration onTheWayFrom() {
        return Duration.ofMinutes(onTheWayFromMinutes);
    }

    public Duration extensionAnswer() {
        return Duration.ofMinutes(extensionAnswerMinutes);
    }

    public Duration choiceWindow() {
        return Duration.ofDays(choiceDays);
    }
}
