package com.example.maidbooking.application;

import com.example.maidbooking.domain.booking.Booking;
import com.example.maidbooking.domain.booking.BookingTask;
import com.example.maidbooking.domain.catalogue.Catalogue;
import com.example.maidbooking.domain.catalogue.CatalogueItem;
import com.example.maidbooking.domain.location.Cities;
import com.example.maidbooking.domain.location.City;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.ValidationException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The catalogue as the apps read it: every service with its prices for a city, ready to show. Also names the
 * tasks of a booking (one task from the booked service for bookings made before the cart).
 */
public final class CatalogueService {

    public record CatalogueView(String city, List<Catalogue.Category> categories, List<ServiceView> services) {
    }

    /** One service as the apps show it; {@code skill} is the professional skill it needs, to find who offers it. */
    public record ServiceView(String id, String name, String category, String image, String badge,
                              String ratingLabel, String fromPriceLabel, String fromMrpLabel, int defaultMinutes,
                              List<DurationView> durations, String summary, List<String> included,
                              List<String> excluded, List<CatalogueItem.Step> steps, List<CatalogueItem.Faq> faqs,
                              List<String> pairsWith, String skill) {
    }

    public record DurationView(int minutes, String label, String priceLabel, String mrpLabel) {
    }

    private final CatalogueBook book;

    public CatalogueService(CatalogueBook book) {
        this.book = book;
    }

    /** What customers can book now: the current version without the services no longer sold. */
    public Catalogue catalogue() {
        return book.current().catalogue().onSale();
    }

    public Optional<CatalogueItem> item(String serviceId) {
        return catalogue().item(serviceId);
    }

    /** Every service priced for the city (an id, name or alias; the default city when left out). */
    public CatalogueView view(String city) {
        City place = city(city);
        Catalogue catalogue = catalogue();
        List<ServiceView> services = catalogue.services().stream().map(item -> view(catalogue, item, place.id()))
                .toList();
        return new CatalogueView(place.id(), catalogue.categories(), services);
    }

    /** A catalogue city for an id, name or alias; the default city when blank. */
    public static City city(String city) {
        if (city == null || city.isBlank()) {
            return Cities.byId(Cities.DEFAULT_ID).orElseThrow();
        }
        try {
            return Cities.require(city, "city");
        } catch (ValidationException e) {
            throw ValidationException.field("city", "Pick a city from the list");
        }
    }

    /** What the booking is for: its tasks, or for an older booking one task from the booked service. */
    public List<BookingTask> tasksOf(Booking booking) {
        if (!booking.tasks().isEmpty()) {
            return booking.tasks();
        }
        int minutes = (int) booking.occurrences().get(0).slot().duration().toMinutes();
        return List.of(new BookingTask(skillId(booking.service()), skillName(booking.service()), minutes,
                booking.service()));
    }

    /** The picture for a booking: its first task's service, else its skill's. */
    public String imageOf(Booking booking) {
        return booking.tasks().stream().findFirst()
                .flatMap(task -> book.current().catalogue().item(task.serviceId())) // a service no longer sold too
                .map(CatalogueItem::image)
                .orElseGet(() -> skillImage(booking.service()));
    }

    public String skillName(Skill skill) {
        Catalogue.SkillInfo info = catalogue().skills().get(skill);
        if (info != null && info.name() != null) {
            return info.name();
        }
        String words = skill.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    public String skillImage(Skill skill) {
        Catalogue.SkillInfo info = catalogue().skills().get(skill);
        return info == null ? catalogue().heroImage() : info.image();
    }

    private static String skillId(Skill skill) {
        return skill.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static ServiceView view(Catalogue catalogue, CatalogueItem item, String cityId) {
        List<DurationView> durations = item.durations().stream()
                .map(d -> new DurationView(d.minutes(), Labels.minutes(d.minutes()),
                        Labels.rupees(catalogue.price(d, cityId)), Labels.rupees(catalogue.mrp(d, cityId))))
                .toList();
        CatalogueItem.DurationPrice shortest = item.durations().get(0);
        return new ServiceView(item.id(), item.name(), item.category(), item.image(), item.badge(),
                Labels.rating(item.rating(), item.ratingCount()), Labels.rupees(catalogue.price(shortest, cityId)),
                Labels.rupees(catalogue.mrp(shortest, cityId)), item.defaultMinutes(), durations, item.summary(),
                item.included(), item.excluded(), item.steps(), item.faqs(), item.pairsWith(),
                item.skill().name());
    }
}
