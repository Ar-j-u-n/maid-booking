package com.example.maidbooking.domain.relationship;

import com.example.maidbooking.domain.shared.ValidationException;

/** A rating is 1 to 5 whole stars. */
final class Stars {

    private Stars() {
    }

    static void check(int stars) {
        if (stars < 1 || stars > 5) {
            throw ValidationException.field("stars", "Pick 1 to 5 stars");
        }
    }
}
