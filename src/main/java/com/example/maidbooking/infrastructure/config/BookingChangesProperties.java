package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.application.BookingChangeRules;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** {@code booking-changes.*}: the rules for changing a booking after it is made; see {@link BookingChangeRules}. */
@ConfigurationProperties(prefix = "booking-changes")
public record BookingChangesProperties(Integer rescheduleNoticeMinutes, Integer maxReschedules,
                                       Integer onTheWayFromMinutes, List<Integer> extensionMinutes,
                                       BigDecimal extensionPricePerHalfHour, Integer extensionAnswerMinutes,
                                       Integer maxExtraMinutes, Integer choiceDays, Integer creditBonusPercent,
                                       Long sweepSeconds) {

    /** The rules, with the standard value for anything not set. */
    public BookingChangeRules rules() {
        BookingChangeRules standard = BookingChangeRules.standard();
        return new BookingChangeRules(
                or(rescheduleNoticeMinutes, standard.rescheduleNoticeMinutes()),
                or(maxReschedules, standard.maxReschedules()),
                or(onTheWayFromMinutes, standard.onTheWayFromMinutes()),
                extensionMinutes == null ? standard.extensionMinutes() : extensionMinutes,
                extensionPricePerHalfHour == null ? standard.extensionPricePerHalfHour() : extensionPricePerHalfHour,
                or(extensionAnswerMinutes, standard.extensionAnswerMinutes()),
                or(maxExtraMinutes, standard.maxExtraMinutes()),
                or(choiceDays, standard.choiceDays()),
                or(creditBonusPercent, standard.creditBonusPercent()));
    }

    /** How often unanswered requests for more time and unchosen recoveries are settled; 0 turns it off. */
    public long sweepEverySeconds() {
        return sweepSeconds == null ? 60 : sweepSeconds;
    }

    private static int or(Integer value, int fallback) {
        return value == null ? fallback : value;
    }
}
