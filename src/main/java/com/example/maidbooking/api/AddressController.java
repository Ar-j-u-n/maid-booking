package com.example.maidbooking.api;

import com.example.maidbooking.application.AddressService;
import com.example.maidbooking.application.AddressText;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.domain.location.Address;
import com.example.maidbooking.domain.location.AddressLabel;
import com.example.maidbooking.domain.shared.ValidationException;
import java.util.List;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The signed-in customer's saved addresses (at most 10). Another account's address answers 404; a partner or
 * admin account gets 403 WRONG_ROLE.
 */
@RestController
@RequestMapping("/api/v1/me/addresses")
@Access(Access.Level.SIGNED_IN)
public class AddressController {

    /**
     * {@code label}: HOME, WORK or OTHER (OTHER when left out); {@code name}: the customer's own name for it
     * (optional, up to 30 characters). {@code house}, {@code area} and a 6-digit
     * {@code pincode} are required; {@code city} is a catalogue id (found from the pincode or location when left
     * out); {@code street}, {@code landmark}, {@code lat} and {@code lng} are optional. A bad address is a 400
     * with {@code errors: {field: message}} for every wrong field.
     */
    public record AddressRequest(String label, String name, String house, String street, String area,
                                 String landmark, String city, String pincode, Double lat, Double lng) {
        AddressService.Details toDetails() {
            return new AddressService.Details(label(label), name, house, street, area, landmark, city, pincode, lat,
                    lng);
        }

        private static AddressLabel label(String value) {
            if (value == null || value.isBlank()) {
                return AddressLabel.OTHER;
            }
            try {
                return AddressLabel.valueOf(value.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw ValidationException.field("label", "Choose Home, Work or Other");
            }
        }
    }

    /** {@code title} ("Home", "Work", or the customer's own name) and {@code subtitle} (one line) are ready to show. */
    public record AddressResponse(String id, String label, String name, String house, String street, String area,
                                  String landmark, String city, String pincode, Double lat, Double lng, String title,
                                  String subtitle) {
        static AddressResponse of(Address address) {
            return new AddressResponse(address.id(), address.label().name(), address.name(), address.house(),
                    address.street(), address.area(), address.landmark(), address.city(), address.pincode(),
                    address.lat(), address.lng(), AddressText.title(address), AddressText.subtitle(address));
        }
    }

    private final AddressService addresses;

    public AddressController(AddressService addresses) {
        this.addresses = addresses;
    }

    /** Oldest first. */
    @GetMapping
    public List<AddressResponse> list(@RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                      Principal me) {
        return addresses.list(me).stream().map(AddressResponse::of).toList();
    }

    /** 409 ADDRESS_LIMIT when 10 are saved already. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AddressResponse add(@RequestBody AddressRequest request,
                               @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return AddressResponse.of(addresses.add(me, request.toDetails()));
    }

    /** Replaces the whole address. */
    @PutMapping("/{addressId}")
    public AddressResponse update(@PathVariable String addressId, @RequestBody AddressRequest request,
                                  @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return AddressResponse.of(addresses.update(me, addressId, request.toDetails()));
    }

    @DeleteMapping("/{addressId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable String addressId,
                       @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        addresses.remove(me, addressId);
    }
}
