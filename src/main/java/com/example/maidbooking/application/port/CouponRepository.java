package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.promo.Coupon;
import java.util.List;
import java.util.Optional;

/** Coupons by code. Saving one with a code already there replaces it. */
public interface CouponRepository {

    Optional<Coupon> findByCode(String code);

    /** Newest first. */
    List<Coupon> findAll();

    Coupon save(Coupon coupon);
}
