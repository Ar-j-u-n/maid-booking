package com.example.maidbooking.domain.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** What each admin role can read and change: the one table the server and the portal both follow. */
class AdminAreaTest {

    @Test
    void ownersCanChangeEverything() {
        assertThat(AdminArea.values()).allMatch(area -> area.canChange(AdminRole.OWNER) && area.canRead(AdminRole.OWNER));
    }

    @Test
    void eachRoleChangesOnlyItsOwnAreas() {
        assertThat(changes(AdminRole.OPERATIONS)).containsExactlyInAnyOrder(AdminArea.GENERAL,
                AdminArea.PROFESSIONALS, AdminArea.DOCUMENTS, AdminArea.CUSTOMERS, AdminArea.BOOKINGS,
                AdminArea.BOOKING_NOTES, AdminArea.BOOKING_CANCELLATIONS, AdminArea.SUPPORT_CASES, AdminArea.CATALOGUE);
        assertThat(changes(AdminRole.FINANCE)).containsExactlyInAnyOrder(AdminArea.BOOKING_NOTES,
                AdminArea.BOOKING_CANCELLATIONS, AdminArea.SUPPORT_CASES, AdminArea.MONEY, AdminArea.RULES, AdminArea.COUPONS);
        // Support settles customers' reports: that is their job, refunds included.
        assertThat(changes(AdminRole.SUPPORT)).containsExactlyInAnyOrder(AdminArea.BOOKING_NOTES,
                AdminArea.BOOKING_CANCELLATIONS, AdminArea.SUPPORT_CASES);
    }

    @Test
    void personalDocumentsAndTheAdminListAreReadOnlyByThoseWhoNeedThem() {
        assertThat(AdminArea.DOCUMENTS.canRead(AdminRole.FINANCE)).isFalse();
        assertThat(AdminArea.DOCUMENTS.canRead(AdminRole.SUPPORT)).isFalse();
        assertThat(AdminArea.ADMINS.canRead(AdminRole.OPERATIONS)).isFalse();
        assertThat(AdminArea.BOOKINGS.canRead(AdminRole.SUPPORT)).isTrue();
        assertThat(AdminArea.GENERAL.canRead(null)).isFalse();
    }

    private static AdminArea[] changes(AdminRole role) {
        return Arrays.stream(AdminArea.values()).filter(a -> a.canChange(role)).toArray(AdminArea[]::new);
    }
}
