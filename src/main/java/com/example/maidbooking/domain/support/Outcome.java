package com.example.maidbooking.domain.support;

/**
 * How a report was settled.
 * <ul>
 *   <li>REFUND: part or all of the visit's payment back, to the card or UPI that paid or to Money.</li>
 *   <li>CREDITS: Money credits, paid by the platform (the professional keeps their pay).</li>
 *   <li>REPEAT_VISIT: the visit's full value in Money, to book it again at no cost.</li>
 *   <li>DAMAGE_COVER: a damage claim paid into Money, up to the damage cover for the booking.</li>
 *   <li>NONE: turned down.</li>
 * </ul>
 */
public enum Outcome {
    REFUND,
    CREDITS,
    REPEAT_VISIT,
    DAMAGE_COVER,
    NONE;

    /** Settled with Money credits the platform pays, rather than money back from the payment. */
    public boolean credited() {
        return this == CREDITS || this == REPEAT_VISIT || this == DAMAGE_COVER;
    }
}
