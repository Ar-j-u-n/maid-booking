package com.example.maidbooking.domain.location;

import java.util.List;

/**
 * One city in the {@link Cities} catalogue.
 *
 * @param id              slug, e.g. "bengaluru"; what the API and stored records use
 * @param aliases         old or common names ("Bangalore"), and nearby places that count as the city
 * @param pincodePrefixes the first three digits of the city's pincodes
 * @param lat             latitude of the centre
 * @param lng             longitude of the centre
 */
public record City(String id, String name, String state, List<String> aliases, List<String> pincodePrefixes,
                   double lat, double lng) {

    public City {
        aliases = List.copyOf(aliases);
        pincodePrefixes = List.copyOf(pincodePrefixes);
    }
}
