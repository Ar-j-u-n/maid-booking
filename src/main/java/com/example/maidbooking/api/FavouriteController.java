package com.example.maidbooking.api;

import com.example.maidbooking.application.FavouriteService;
import com.example.maidbooking.application.Principal;
import java.util.List;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

/**
 * The customer's favourite professionals, with what they booked last time. Adding and removing answer with the
 * whole list. 409 NOT_YOUR_PROFESSIONAL (no visit with them yet) or FAVOURITES_FULL.
 */
@RestController
@Access(Access.Level.CUSTOMER)
public class FavouriteController {

    private final FavouriteService favourites;

    public FavouriteController(FavouriteService favourites) {
        this.favourites = favourites;
    }

    @GetMapping("/api/v1/me/favourites")
    public List<FavouriteService.FavouriteView> list(
            @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return favourites.list(me);
    }

    @PutMapping("/api/v1/me/favourites/{maidId}")
    public List<FavouriteService.FavouriteView> add(@PathVariable String maidId,
                                                    @RequestAttribute(value = AuthInterceptor.PRINCIPAL,
                                                            required = false) Principal me) {
        return favourites.add(me, maidId);
    }

    @DeleteMapping("/api/v1/me/favourites/{maidId}")
    public List<FavouriteService.FavouriteView> remove(@PathVariable String maidId,
                                                       @RequestAttribute(value = AuthInterceptor.PRINCIPAL,
                                                               required = false) Principal me) {
        return favourites.remove(me, maidId);
    }
}
