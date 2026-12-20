package com.example.maidbooking.infrastructure.config;

import com.example.maidbooking.domain.booking.BookingStrategy;
import com.example.maidbooking.domain.booking.InstantBookingStrategy;
import com.example.maidbooking.domain.booking.RecurringBookingStrategy;
import com.example.maidbooking.domain.booking.ScheduledBookingStrategy;
import com.example.maidbooking.domain.discovery.GenderPreferenceFilter;
import com.example.maidbooking.domain.discovery.LocalityFilter;
import com.example.maidbooking.domain.discovery.MaidFilterStrategy;
import com.example.maidbooking.domain.discovery.MaxPriceFilter;
import com.example.maidbooking.domain.discovery.MinRatingFilter;
import com.example.maidbooking.domain.discovery.RequiredSkillsFilter;
import com.example.maidbooking.domain.discovery.ServiceTypeFilter;
import com.example.maidbooking.domain.payment.BalancePaymentStrategy;
import com.example.maidbooking.domain.payment.CardPaymentStrategy;
import com.example.maidbooking.domain.payment.PaymentMethodStrategy;
import com.example.maidbooking.domain.payment.UpiPaymentStrategy;
import com.example.maidbooking.domain.payment.WalletPaymentStrategy;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The pluggable pieces. Adding a booking type, payment method or search filter = one more bean here. */
@Configuration
public class StrategyConfig {

    // Booking types
    @Bean
    public BookingStrategy instantBookingStrategy() {
        return new InstantBookingStrategy();
    }

    @Bean
    public BookingStrategy scheduledBookingStrategy() {
        return new ScheduledBookingStrategy();
    }

    @Bean
    public BookingStrategy recurringBookingStrategy(@Value("${booking.recurring.horizon-days:90}") long horizonDays) {
        return new RecurringBookingStrategy(Duration.ofDays(horizonDays));
    }

    // Payment methods
    @Bean
    public PaymentMethodStrategy cardPaymentStrategy() {
        return new CardPaymentStrategy();
    }

    @Bean
    public PaymentMethodStrategy upiPaymentStrategy() {
        return new UpiPaymentStrategy();
    }

    @Bean
    public PaymentMethodStrategy walletPaymentStrategy() {
        return new WalletPaymentStrategy();
    }

    @Bean
    public PaymentMethodStrategy balancePaymentStrategy() {
        return new BalancePaymentStrategy();
    }

    // Search filters
    @Bean
    public MaidFilterStrategy localityFilter() {
        return new LocalityFilter();
    }

    @Bean
    public MaidFilterStrategy serviceTypeFilter() {
        return new ServiceTypeFilter();
    }

    @Bean
    public MaidFilterStrategy minRatingFilter() {
        return new MinRatingFilter();
    }

    @Bean
    public MaidFilterStrategy maxPriceFilter() {
        return new MaxPriceFilter();
    }

    @Bean
    public MaidFilterStrategy requiredSkillsFilter() {
        return new RequiredSkillsFilter();
    }

    @Bean
    public MaidFilterStrategy genderPreferenceFilter() {
        return new GenderPreferenceFilter();
    }

}
