package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AddressRepository;
import com.example.maidbooking.application.port.MaidLockManager;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.location.Address;
import com.example.maidbooking.domain.location.AddressLabel;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import java.time.Clock;
import java.util.List;
import java.util.Map;

/**
 * A signed-in customer's saved addresses: at most {@value #MAX_PER_CUSTOMER}. Someone else's address is
 * answered as not found. Every change is audited against the customer's account.
 */
public final class AddressService {

    public static final int MAX_PER_CUSTOMER = 10;

    /** What the customer sends to add or change an address; see {@link Address} for the rules. */
    public record Details(AddressLabel label, String name, String house, String street, String area,
                          String landmark, String city, String pincode, Double lat, Double lng) {

        public Details(AddressLabel label, String house, String street, String area, String landmark, String city,
                       String pincode, Double lat, Double lng) {
            this(label, null, house, street, area, landmark, city, pincode, lat, lng);
        }
    }

    private final AddressRepository addresses;
    private final MaidLockManager locks;
    private final AuditTrail audit;
    private final Clock clock;

    public AddressService(AddressRepository addresses, MaidLockManager locks, AuditTrail audit, Clock clock) {
        this.addresses = addresses;
        this.locks = locks;
        this.audit = audit;
        this.clock = clock;
    }

    public List<Address> list(Principal me) {
        return addresses.findByAccountId(customer(me));
    }

    /** One of the customer's own addresses; someone else's is not found. */
    public Address get(Principal me, String addressId) {
        return own(customer(me), addressId);
    }

    public Address add(Principal me, Details details) {
        String accountId = customer(me);
        Address saved = locks.withLock(lockKey(accountId), () -> {
            if (addresses.findByAccountId(accountId).size() >= MAX_PER_CUSTOMER) {
                throw new ConflictException("You can save up to " + MAX_PER_CUSTOMER
                        + " addresses: remove one to add another", "ADDRESS_LIMIT");
            }
            return addresses.save(Address.create(accountId, details.label(), details.name(), details.house(),
                    details.street(),
                    details.area(), details.landmark(), details.city(), details.pincode(), details.lat(),
                    details.lng(), clock.instant()));
        });
        audit.record(me, "ADDRESS_ADDED", "account", accountId, detail(saved));
        return saved;
    }

    /** Replaces every field of one of the customer's addresses. */
    public Address update(Principal me, String addressId, Details details) {
        String accountId = customer(me);
        Address saved = locks.withLock(lockKey(accountId), () -> addresses.save(own(accountId, addressId)
                .replacedBy(details.label(), details.name(), details.house(), details.street(), details.area(),
                        details.landmark(),
                        details.city(), details.pincode(), details.lat(), details.lng(), clock.instant())));
        audit.record(me, "ADDRESS_CHANGED", "account", accountId, detail(saved));
        return saved;
    }

    public void remove(Principal me, String addressId) {
        String accountId = customer(me);
        Address removed = locks.withLock(lockKey(accountId), () -> {
            Address address = own(accountId, addressId);
            addresses.delete(address.id());
            return address;
        });
        audit.record(me, "ADDRESS_REMOVED", "account", accountId, detail(removed));
    }

    private Address own(String accountId, String addressId) {
        return addresses.findById(addressId).filter(a -> a.accountId().equals(accountId))
                .orElseThrow(() -> new NotFoundException("Address", addressId));
    }

    private static String customer(Principal me) {
        if (me == null) {
            throw new UnauthorizedException(Words.say("common.signIn"), "SIGN_IN_REQUIRED");
        }
        me.require(Role.CUSTOMER);
        return me.accountId();
    }

    private static String lockKey(String accountId) {
        return "addresses:" + accountId;
    }

    private static Map<String, String> detail(Address address) {
        return address.city() == null ? Map.of("addressId", address.id(), "label", address.label().name())
                : Map.of("addressId", address.id(), "label", address.label().name(), "city", address.city());
    }
}
