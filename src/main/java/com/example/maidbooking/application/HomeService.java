package com.example.maidbooking.application;

import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.catalogue.Catalogue;
import com.example.maidbooking.domain.location.Address;
import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.location.City;
import com.example.maidbooking.domain.maid.Maid;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * The customer app's home screen, ready to show: where (the chosen address or the city), the Money balance and
 * the invite reward, the hero, whether Instant is open, the service sections, a notice for a city we don't serve yet,
 * and the quiet sign-off at the foot of the page.
 */
public final class HomeService {

    public record HomeView(Header header, Badge wallet, Badge gift, Hero hero, CartService.InstantView instant,
                           Schedule schedule, List<Section> sections, Notice notice, SignOff signOff) {
    }

    public record Header(String title, String subtitle) {
    }

    /** {@code badge} is null when there is nothing to show next to the icon. */
    public record Badge(String badge) {
    }

    public record Hero(String title) {
    }

    public record Schedule(String title, String action) {
    }

    public record Section(String title, String subtitle, List<String> serviceIds) {
    }

    /** The brand name set large and greyed out where the page ends, so the end of the list reads as an ending. */
    public record SignOff(String wordmark) {
    }

    public record Notice(String title, String body, String action) {
    }

    private final CatalogueService catalogue;
    private final CartService cart;
    private final MaidRepository maids;
    private final AddressService addresses;
    private final WalletService wallets;

    public HomeService(CatalogueService catalogue, CartService cart, MaidRepository maids, AddressService addresses,
                       WalletService wallets) {
        this.catalogue = catalogue;
        this.cart = cart;
        this.maids = maids;
        this.addresses = addresses;
        this.wallets = wallets;
    }

    /**
     * @param city      an id, name or alias; the address's city wins when an address is given
     * @param addressId one of the signed-in customer's addresses (404 if it isn't theirs); ignored when signed out
     */
    public HomeView home(Principal me, String city, String addressId) {
        boolean customer = me != null && me.is(Role.CUSTOMER);
        Address address = customer && addressId != null && !addressId.isBlank() ? addresses.get(me, addressId) : null;
        City place = address != null && address.city() != null ? Cities.byId(address.city()).orElseThrow()
                : CatalogueService.city(city);
        Header header = address != null ? new Header(AddressText.title(address), AddressText.subtitle(address))
                : new Header(place.name(), Words.say("home.addYourAddressVisit"));

        Badge wallet = new Badge(null);
        if (customer) {
            BigDecimal balance = wallets.wallet(me.accountId()).total();
            wallet = new Badge(balance.signum() > 0 ? Labels.rupees(balance) : null);
        }
        int reward = wallets.rules().referrerReward();
        Badge gift = new Badge(reward > 0 ? Labels.rupees(reward) : null);

        Catalogue all = catalogue.catalogue();
        Hero hero = new Hero(Words.say("home.hero"));
        Schedule schedule = new Schedule(Words.say("home.schedule"), Words.say("home.pickSlot"));

        List<Maid> listed = maids.findAll().stream().filter(Maid::isListed).toList();
        List<Maid> here = listed.stream().filter(m -> m.isIn(place.id())).toList();
        SignOff signOff = new SignOff(Words.say("home.signOff.wordmark"));
        if (here.isEmpty()) {
            return new HomeView(header, wallet, gift, hero,
                    new CartService.InstantView(false, Words.say("home.instant"),
                            Words.say("home.notHere.caption", "city", place.name())),
                    schedule, List.of(),
                    new Notice(Words.say("home.notHere.title", "city", place.name()),
                            Words.say("home.notHere.body", "city", place.name()),
                            Words.say("home.notifyMe")),
                    signOff);
        }
        List<Section> sections = new ArrayList<>();
        all.sections().forEach(s -> sections.add(new Section(s.title(), s.subtitle(), s.serviceIds())));
        sections.add(new Section(Words.say("home.allHouseHelpServices"), Words.say("home.addTasksThenBook"),
                all.serviceIds()));
        return new HomeView(header, wallet, gift, hero, cart.instantFor(place.id()), schedule, sections, null,
                signOff);
    }
}
