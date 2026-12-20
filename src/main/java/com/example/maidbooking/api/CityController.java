package com.example.maidbooking.api;

import com.example.maidbooking.application.CityService;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.domain.location.WaitlistEntry;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Public: the city list, finding the city for a place, and asking us to come to yours. */
@RestController
@RequestMapping("/api/v1")
@Access(Access.Level.PUBLIC)
public class CityController {

    /** A catalogue city; {@code served} when it has at least one approved professional. */
    public record CityResponse(String id, String name, String state, boolean served, long professionals) {
        static CityResponse of(CityService.CityStatus status) {
            return new CityResponse(status.city().id(), status.city().name(), status.city().state(),
                    status.served(), status.professionals());
        }
    }

    /** {@code city} as typed; {@code pincode} and {@code mobile} are optional. */
    public record WaitlistRequest(String city, String pincode, String mobile) {
    }

    /** {@code cityId}: the catalogue city the typed name or pincode matched, or null. */
    public record WaitlistResponse(String id, String city, String cityId, String pincode, String mobile,
                                   Instant createdAt) {
        static WaitlistResponse of(WaitlistEntry entry) {
            return new WaitlistResponse(entry.id(), entry.city(), entry.cityId(), entry.pincode(), entry.mobile(),
                    entry.createdAt());
        }
    }

    private final CityService cities;

    public CityController(CityService cities) {
        this.cities = cities;
    }

    /** The whole catalogue, served cities first. */
    @GetMapping("/cities")
    public List<CityResponse> cities() {
        return cities.cities().stream().map(CityResponse::of).toList();
    }

    /**
     * The catalogue city for a place: by {@code name} (or alias), else {@code pincode}, else the nearest centre
     * to {@code lat}/{@code lng} within 40 km. 404 with code CITY_UNKNOWN when it isn't in the list.
     */
    @GetMapping("/cities/match")
    public CityResponse match(@RequestParam(required = false) String name,
                              @RequestParam(required = false) String pincode,
                              @RequestParam(required = false) Double lat,
                              @RequestParam(required = false) Double lng) {
        return CityResponse.of(cities.match(name, pincode, lat, lng));
    }

    /** Asks to hear when we arrive. Asking again with the same number for the same city is kept once. */
    @PostMapping("/waitlist")
    @ResponseStatus(HttpStatus.CREATED)
    public WaitlistResponse joinWaitlist(@RequestBody WaitlistRequest request,
                                         @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                         Principal me) {
        return WaitlistResponse.of(cities.joinWaitlist(me, request.city(), request.pincode(), request.mobile()));
    }
}
