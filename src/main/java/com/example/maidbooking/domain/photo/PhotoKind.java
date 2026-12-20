package com.example.maidbooking.domain.photo;

/**
 * When a visit photo was taken: {@link #BEFORE} the work (after "I've arrived", before the start code) or
 * {@link #AFTER} it (while the visit is under way, before it is finished).
 */
public enum PhotoKind {
    BEFORE,
    AFTER
}
