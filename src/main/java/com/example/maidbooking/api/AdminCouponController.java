package com.example.maidbooking.api;

import com.example.maidbooking.domain.admin.AdminArea;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.PromoService;
import com.example.maidbooking.domain.promo.Coupon;
import java.time.Instant;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Coupons for admins: every coupon with how many visits have used it, and setting one up or changing it. */
@RestController
@Area(AdminArea.COUPONS)
@Access(Access.Level.ADMIN)
public class AdminCouponController {

    public record CouponView(Coupon coupon, String conditions, long used) {
    }

    /** One coupon as the portal sends it; the code is in the path and can't change. */
    public record CouponRequest(String title, String description, Coupon.Kind kind, int amount, Integer maxDiscount,
                                int minOrder, Instant validFrom, Instant validUntil, boolean firstBookingOnly,
                                int perCustomer, boolean active) {
    }

    private final PromoService promos;

    public AdminCouponController(PromoService promos) {
        this.promos = promos;
    }

    @GetMapping("/api/v1/admin/coupons")
    public List<CouponView> coupons(
            @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return promos.allCoupons(me).stream()
                .map(line -> new CouponView(line.coupon(), line.coupon().conditions(), line.used()))
                .toList();
    }

    /** Sets up the coupon, or changes the one with this code; 400 with {@code errors} per field. */
    @PutMapping("/api/v1/admin/coupons/{code}")
    public CouponView save(@PathVariable String code, @RequestBody CouponRequest request,
                           @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        Coupon saved = promos.saveCoupon(me, new PromoService.CouponDraft(code, request.title(),
                request.description(), request.kind(), request.amount(), request.maxDiscount(), request.minOrder(),
                request.validFrom(), request.validUntil(), request.firstBookingOnly(), request.perCustomer(),
                request.active()));
        long used = promos.allCoupons(me).stream().filter(l -> l.coupon().code().equals(saved.code()))
                .mapToLong(PromoService.CouponLine::used).findFirst().orElse(0);
        return new CouponView(saved, saved.conditions(), used);
    }
}
