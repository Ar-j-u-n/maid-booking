package com.example.maidbooking.api.dto;

/**
 * A booking ready to show in a list: {@code Sweeping & Mopping + 1 more}, {@code Priya S · 60 mins},
 * {@code Tomorrow, 9:00 am}, {@code Confirmed}, the picture of its first task, and {@code #C2C8593B}, the short
 * reference a customer gives support (never the raw id). {@code note}, when there is one, says what happened to it
 * that the customer should know: "Asha couldn't take it, so we've asked Priya."
 */
public record BookingDisplay(String title, String subtitle, String whenLabel, String statusLabel, String image,
                             String reference, String note) {
}
