package com.example.maidbooking.infrastructure.seed;

import com.example.maidbooking.domain.maid.AvailabilityWindow;
import com.example.maidbooking.domain.maid.Gender;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.MaidProfile;
import com.example.maidbooking.domain.maid.PartnerStatus;
import com.example.maidbooking.domain.maid.Pricing;
import com.example.maidbooking.domain.maid.Skill;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Nine professionals, three in each Bengaluru locality: the same people, ids, prices, hours and days off
 * as the Maid on Demand app's built-in data, so the app shows the same catalogue against either backend.
 * Prices are per 60-minute visit, stored as each service's hourly rate. Each has a partner-app login mobile,
 * 9000000001 (Asha) to 9000000009 (Geetha), in the order listed.
 *
 * <p>{@link #otherCities()} adds three professionals in each of Mumbai, Delhi, Hyderabad, Chennai, Pune, Kolkata
 * and Ahmedabad (logins 9000000201 to 9000000221). All names are fictional.
 *
 * <p>For the cart (one professional for every task), every city has professionals for cleaning, dishes, cooking
 * and laundry, at least one who does all four, and Bengaluru, Mumbai and Delhi have babysitting and elder care help.
 */
public final class DemoMaids {

    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    private DemoMaids() {
    }

    public static List<Maid> all() {
        return List.of(
                maid("pro-asha", "9000000001", "Asha Nair", "Indiranagar", Gender.FEMALE, 4.8, 214, 9,
                        List.of("Kannada", "Malayalam", "English"),
                        "Known for spotless kitchens, careful laundry and patient work around kids and pets.",
                        Map.of(Skill.CLEANING, 449, Skill.COOKING, 549, Skill.DISHWASHING, 299, Skill.LAUNDRY, 399,
                                Skill.BABYSITTING, 529), 7, 21, Set.of()),
                boosts(maid("pro-lakshmi", "9000000002", "Lakshmi Gowda", "Indiranagar", Gender.FEMALE, 4.9, 388, 12,
                        List.of("Kannada", "Hindi"),
                        "Deep-clean specialist. Brings eco-friendly supplies to every visit.",
                        Map.of(Skill.CLEANING, 499, Skill.DISHWASHING, 349, Skill.LAUNDRY, 429), 7, 15, Set.of(DayOfWeek.SUNDAY))),
                maid("pro-farida", "9000000003", "Farida Begum", "Indiranagar", Gender.FEMALE, 4.4, 96, 5,
                        List.of("Hindi", "Urdu", "Kannada"),
                        "Home-style North Indian and Hyderabadi cooking; happy to follow your recipes.",
                        Map.of(Skill.COOKING, 599, Skill.DISHWASHING, 279), 10, 21, Set.of()),
                maid("pro-meena", "9000000004", "Meena Raj", "Koramangala", Gender.FEMALE, 4.7, 167, 8,
                        List.of("Tamil", "Kannada", "English"),
                        "South Indian meals, tiffins and meal prep for the week.",
                        Map.of(Skill.COOKING, 529, Skill.CLEANING, 429, Skill.DISHWASHING, 289, Skill.LAUNDRY, 389), 7, 21,
                        Set.of()),
                boosts(maid("pro-ravi", "9000000005", "Ravi Kumar", "Koramangala", Gender.MALE, 4.2, 58, 3,
                        List.of("Kannada", "Telugu"),
                        "Fast, thorough cleaning for apartments and offices.",
                        Map.of(Skill.CLEANING, 349, Skill.DISHWASHING, 249, Skill.LAUNDRY, 329), 7, 19, Set.of())),
                maid("pro-sunita", "9000000006", "Sunita Devi", "Koramangala", Gender.FEMALE, 4.6, 241, 10,
                        List.of("Hindi", "Bengali"),
                        "Bengali and North Indian cooking, light cleaning on request.",
                        Map.of(Skill.COOKING, 579, Skill.CLEANING, 399, Skill.DISHWASHING, 299, Skill.LAUNDRY, 369), 7, 21,
                        Set.of(DayOfWeek.WEDNESDAY)),
                maid("pro-kavya", "9000000007", "Kavya Reddy", "HSR Layout", Gender.FEMALE, 4.8, 153, 6,
                        List.of("Telugu", "Kannada", "English"),
                        "Organised and quick; great with post-party clean-ups.",
                        Map.of(Skill.CLEANING, 469, Skill.DISHWASHING, 319, Skill.LAUNDRY, 409), 7, 21, Set.of()),
                maid("pro-prakash", "9000000008", "Prakash Shetty", "HSR Layout", Gender.MALE, 4.3, 72, 4,
                        List.of("Kannada", "Tulu", "Hindi"),
                        "Mangalorean and Udupi cooking; early-morning visits.",
                        Map.of(Skill.COOKING, 499, Skill.DISHWASHING, 259), 7, 13, Set.of()),
                maid("pro-geetha", "9000000009", "Geetha Pillai", "HSR Layout", Gender.FEMALE, 4.5, 119, 7,
                        List.of("Malayalam", "Tamil", "English"),
                        "Gentle, detail-focused cleaning; calm and patient with elders and young children.",
                        Map.of(Skill.CLEANING, 419, Skill.COOKING, 489, Skill.DISHWASHING, 289, Skill.LAUNDRY, 379,
                                Skill.ELDER_CARE, 549, Skill.BABYSITTING, 519), 12, 21,
                        Set.of(DayOfWeek.MONDAY)));
    }

    /**
     * Two people who have just signed up in the partner app and wait for review in the admin portal
     * (logins 9000000010 and 9000000011). Customers don't see them until an admin approves them.
     */
    public static List<Maid> applicants() {
        return List.of(
                maid("pro-nisha", "9000000010", "Nisha Thomas", "Koramangala", Gender.FEMALE, 0, 0, 2,
                        List.of("Malayalam", "English"),
                        "Two years with a housekeeping agency; looking for morning cleaning work.",
                        Map.of(Skill.CLEANING, 399, Skill.DISHWASHING, 269), 7, 13, Set.of(DayOfWeek.SUNDAY))
                        .withStatus(PartnerStatus.APPLIED),
                maid("pro-deepa", "9000000011", "Deepa Kulkarni", "HSR Layout", Gender.FEMALE, 0, 0, 6,
                        List.of("Marathi", "Kannada", "Hindi"),
                        "Home cook: Maharashtrian and Karnataka meals, tiffins for working couples.",
                        Map.of(Skill.COOKING, 519), 9, 20, Set.of())
                        .withStatus(PartnerStatus.APPLIED));
    }

    /** Three approved professionals in each of seven more cities, ids "pro-<first name>-<city>". */
    public static List<Maid> otherCities() {
        return List.of(
                // Mumbai
                in("mumbai", maid("pro-sanjana-mumbai", "9000000201", "Sanjana Patil", "Andheri West", Gender.FEMALE,
                        4.7, 182, 8, List.of("Marathi", "Hindi", "English"),
                        "Quick, tidy cleaning for busy flats; always on time for early slots.",
                        Map.of(Skill.CLEANING, 479, Skill.DISHWASHING, 319, Skill.LAUNDRY, 419, Skill.COOKING, 559), 7, 20,
                        Set.of(DayOfWeek.SUNDAY))),
                in("mumbai", maid("pro-rohan-mumbai", "9000000202", "Rohan Sawant", "Powai", Gender.MALE, 4.4, 77, 4,
                        List.of("Marathi", "Hindi"),
                        "Kitchen and bathroom deep cleans, worked through a checklist.",
                        Map.of(Skill.CLEANING, 449, Skill.DISHWASHING, 289, Skill.LAUNDRY, 399), 8, 19, Set.of())),
                in("mumbai", maid("pro-shabana-mumbai", "9000000203", "Shabana Shaikh", "Bandra West", Gender.FEMALE,
                        4.8, 236, 11, List.of("Hindi", "Urdu", "Marathi"),
                        "Mughlai, Konkani and everyday home cooking; also helps with children and elders at home.",
                        Map.of(Skill.COOKING, 589, Skill.DISHWASHING, 299, Skill.CLEANING, 469, Skill.LAUNDRY, 409,
                                Skill.BABYSITTING, 549, Skill.ELDER_CARE, 569), 9, 21, Set.of(DayOfWeek.FRIDAY))),
                // Delhi
                in("delhi", maid("pro-pooja-delhi", "9000000204", "Pooja Verma", "Lajpat Nagar", Gender.FEMALE, 4.6,
                        158, 7, List.of("Hindi", "Punjabi", "English"),
                        "Punjabi and North Indian meals; fresh rotis and sabzi, and an extra pair of hands with kids.",
                        Map.of(Skill.COOKING, 549, Skill.DISHWASHING, 279, Skill.LAUNDRY, 359, Skill.BABYSITTING, 529), 7, 14,
                        Set.of())),
                in("delhi", maid("pro-sunil-delhi", "9000000205", "Sunil Yadav", "Dwarka", Gender.MALE, 4.3, 64, 5,
                        List.of("Hindi"),
                        "Thorough floor and kitchen cleaning; works quietly around a home office.",
                        Map.of(Skill.CLEANING, 399, Skill.DISHWASHING, 259, Skill.LAUNDRY, 349), 7, 19,
                        Set.of(DayOfWeek.TUESDAY))),
                in("delhi", maid("pro-harpreet-delhi", "9000000206", "Harpreet Kaur", "Saket", Gender.FEMALE, 4.9, 301,
                        13, List.of("Punjabi", "Hindi", "English"),
                        "Deep cleaning and organising; also trusted with elder care and babysitting help.",
                        Map.of(Skill.CLEANING, 499, Skill.COOKING, 569, Skill.DISHWASHING, 319, Skill.LAUNDRY, 429,
                                Skill.ELDER_CARE, 579, Skill.BABYSITTING, 549), 8, 20, Set.of())),
                // Hyderabad
                in("hyderabad", maid("pro-swathi-hyderabad", "9000000207", "Swathi Rao", "Gachibowli", Gender.FEMALE,
                        4.7, 171, 6, List.of("Telugu", "Hindi", "English"),
                        "Andhra and Telangana home cooking, mild or spicy as you like.",
                        Map.of(Skill.COOKING, 529, Skill.DISHWASHING, 289, Skill.CLEANING, 429, Skill.LAUNDRY, 379), 7, 21,
                        Set.of())),
                in("hyderabad", maid("pro-imran-hyderabad", "9000000208", "Imran Siddiqui", "Banjara Hills",
                        Gender.MALE, 4.5, 98, 6, List.of("Urdu", "Hindi", "Telugu"),
                        "Hyderabadi biryani and everyday meals; clears the kitchen before leaving.",
                        Map.of(Skill.COOKING, 579, Skill.DISHWASHING, 299), 10, 21, Set.of())),
                in("hyderabad", maid("pro-latha-hyderabad", "9000000209", "Latha Naidu", "Kondapur", Gender.FEMALE,
                        4.4, 89, 4, List.of("Telugu", "Kannada"),
                        "Careful cleaning for family homes, with the supplies you prefer.",
                        Map.of(Skill.CLEANING, 419, Skill.DISHWASHING, 269, Skill.LAUNDRY, 359), 7, 15,
                        Set.of(DayOfWeek.SUNDAY))),
                // Chennai
                in("chennai", maid("pro-revathi-chennai", "9000000210", "Revathi Subramanian", "Adyar",
                        Gender.FEMALE, 4.8, 244, 10, List.of("Tamil", "English"),
                        "Tamil home cooking: sambar, rasam, kootu and tiffin items.",
                        Map.of(Skill.COOKING, 519, Skill.DISHWASHING, 279), 7, 14, Set.of())),
                in("chennai", maid("pro-karthik-chennai", "9000000211", "Karthik Murugan", "Velachery", Gender.MALE,
                        4.2, 51, 3, List.of("Tamil", "Telugu"),
                        "Fast, careful apartment cleaning, weekends included.",
                        Map.of(Skill.CLEANING, 379, Skill.DISHWASHING, 249, Skill.LAUNDRY, 339), 8, 20, Set.of())),
                in("chennai", maid("pro-selvi-chennai", "9000000212", "Selvi Arumugam", "Anna Nagar", Gender.FEMALE,
                        4.6, 133, 9, List.of("Tamil"),
                        "Cleaning, dishes and simple meals for big households; patient with elders at home.",
                        Map.of(Skill.CLEANING, 429, Skill.COOKING, 499, Skill.DISHWASHING, 279, Skill.LAUNDRY, 369), 7, 19,
                        Set.of(DayOfWeek.THURSDAY))),
                // Pune
                in("pune", maid("pro-snehal-pune", "9000000213", "Snehal Joshi", "Kothrud", Gender.FEMALE, 4.7, 149, 7,
                        List.of("Marathi", "Hindi"),
                        "Maharashtrian meals, poha and upma; packs lunch boxes for school and office.",
                        Map.of(Skill.COOKING, 509, Skill.DISHWASHING, 269, Skill.LAUNDRY, 349), 7, 15, Set.of())),
                in("pune", maid("pro-amol-pune", "9000000214", "Amol Jadhav", "Baner", Gender.MALE, 4.3, 66, 4,
                        List.of("Marathi", "Hindi", "English"),
                        "Detailed cleaning for flats and studios; brings microfibre cloths.",
                        Map.of(Skill.CLEANING, 409, Skill.DISHWASHING, 259, Skill.LAUNDRY, 349), 8, 20,
                        Set.of(DayOfWeek.MONDAY))),
                in("pune", maid("pro-rupali-pune", "9000000215", "Rupali Kale", "Viman Nagar", Gender.FEMALE, 4.5, 112,
                        6, List.of("Marathi", "Konkani"),
                        "Cleaning and cooking in one visit for small families.",
                        Map.of(Skill.CLEANING, 439, Skill.COOKING, 529, Skill.DISHWASHING, 279, Skill.LAUNDRY, 379), 9, 21,
                        Set.of())),
                // Kolkata
                in("kolkata", maid("pro-mousumi-kolkata", "9000000216", "Mousumi Das", "Salt Lake", Gender.FEMALE,
                        4.8, 207, 12, List.of("Bengali", "Hindi"),
                        "Bengali cooking: fish curries, shukto and dal, following family recipes.",
                        Map.of(Skill.COOKING, 499, Skill.DISHWASHING, 259, Skill.CLEANING, 389, Skill.LAUNDRY, 339), 7, 20,
                        Set.of())),
                in("kolkata", maid("pro-arup-kolkata", "9000000217", "Arup Ghosh", "New Town", Gender.MALE, 4.4, 73, 5,
                        List.of("Bengali", "Hindi", "English"),
                        "Neat, quick cleaning; at ease with modern kitchens and appliances.",
                        Map.of(Skill.CLEANING, 369, Skill.DISHWASHING, 249, Skill.LAUNDRY, 329), 8, 19,
                        Set.of(DayOfWeek.WEDNESDAY))),
                in("kolkata", maid("pro-rina-kolkata", "9000000218", "Rina Mondal", "Ballygunge", Gender.FEMALE, 4.6,
                        128, 8, List.of("Bengali"),
                        "Deep cleaning before festivals and guests; careful with old furniture.",
                        Map.of(Skill.CLEANING, 419, Skill.DISHWASHING, 269), 7, 17, Set.of())),
                // Ahmedabad
                in("ahmedabad", maid("pro-hetal-ahmedabad", "9000000219", "Hetal Patel", "Satellite", Gender.FEMALE,
                        4.7, 165, 9, List.of("Gujarati", "Hindi"),
                        "Gujarati thali, theplas and farsan; Jain cooking on request.",
                        Map.of(Skill.COOKING, 489, Skill.DISHWASHING, 259, Skill.CLEANING, 379, Skill.LAUNDRY, 329), 7, 21,
                        Set.of())),
                in("ahmedabad", maid("pro-jignesh-ahmedabad", "9000000220", "Jignesh Parmar", "Navrangpura",
                        Gender.MALE, 4.3, 58, 3, List.of("Gujarati", "Hindi"),
                        "Tidy cleaning for homes and small offices, evening slots included.",
                        Map.of(Skill.CLEANING, 359, Skill.DISHWASHING, 249, Skill.LAUNDRY, 319), 10, 21, Set.of())),
                in("ahmedabad", boosts(maid("pro-kokila-ahmedabad", "9000000221", "Kokila Rathod", "Bopal", Gender.FEMALE,
                        4.5, 104, 7, List.of("Gujarati", "Hindi"),
                        "Cleaning and dishes for joint families; steady and unhurried.",
                        Map.of(Skill.CLEANING, 399, Skill.DISHWASHING, 269, Skill.LAUNDRY, 339), 7, 16,
                        Set.of(DayOfWeek.SUNDAY)))));
    }

    /** Open to boosted visits outside their hours, so the demo has someone to ask when everyone else is busy. */
    private static Maid boosts(Maid maid) {
        return maid.withSchedule(maid.availability(), maid.skills(), maid.pricing(), true);
    }

    private static Maid in(String city, Maid maid) {
        return maid.withDetails(maid.name(), maid.locality(), city, maid.profile());
    }

    private static Maid maid(String id, String mobile, String name, String locality, Gender gender, double rating, int reviews,
                             int years, List<String> languages, String bio, Map<Skill, Integer> prices,
                             int fromHour, int toHour, Set<DayOfWeek> daysOff) {
        Map<Skill, BigDecimal> rates = new EnumMap<>(Skill.class);
        prices.forEach((skill, price) -> rates.put(skill, BigDecimal.valueOf(price)));
        BigDecimal base = rates.values().stream().min(BigDecimal::compareTo).orElseThrow();
        EnumSet<DayOfWeek> days = EnumSet.allOf(DayOfWeek.class);
        days.removeAll(daysOff);
        AvailabilityWindow hours = new AvailabilityWindow.Weekly(days, LocalTime.of(fromHour, 0), LocalTime.of(toHour, 0));
        return new Maid(id, name, locality, rates.keySet(), new Pricing(base, rates), gender, rating, List.of(hours),
                IST, new MaidProfile(bio, languages, years, reviews, mobile));
    }
}
