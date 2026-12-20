package com.example.maidbooking.api;

import com.example.maidbooking.application.CityService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public: reading the place under the map pin. */
@RestController
@RequestMapping("/api/v1/places")
@Access(Access.Level.OPTIONAL)
public class PlaceController {

    private final CityService cities;

    public PlaceController(CityService cities) {
        this.cities = cities;
    }

    /**
     * What the device's geocoder found ({@code lat}, {@code lng}, {@code street}, {@code area}, {@code city},
     * {@code pincode}), with our city for it, whether we serve it, and a title and one line to show. A place
     * outside our list has {@code cityId} null and a {@code notice}.
     */
    @PostMapping("/resolve")
    public CityService.PlaceView resolve(@RequestBody CityService.Place place) {
        return cities.resolve(place);
    }
}
