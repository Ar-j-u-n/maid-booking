package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.CouponRepository;
import com.example.maidbooking.domain.promo.Coupon;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryCouponRepository implements CouponRepository {

    private final ConcurrentHashMap<String, Coupon> coupons = new ConcurrentHashMap<>();

    @Override
    public Optional<Coupon> findByCode(String code) {
        return Optional.ofNullable(coupons.get(code));
    }

    @Override
    public List<Coupon> findAll() {
        return coupons.values().stream().sorted(Comparator.comparing(Coupon::createdAt).reversed()).toList();
    }

    @Override
    public Coupon save(Coupon coupon) {
        coupons.put(coupon.code(), coupon);
        return coupon;
    }
}
