package com.example.maidbooking.api;

import com.example.maidbooking.domain.admin.AdminArea;
import org.springframework.web.bind.annotation.RequestAttribute;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.api.dto.AvailabilityResponse;
import com.example.maidbooking.api.dto.DaySearchResultResponse;
import com.example.maidbooking.api.dto.DaySlotsResponse;
import com.example.maidbooking.api.dto.MaidResponse;
import com.example.maidbooking.api.dto.MaidSearchResultResponse;
import com.example.maidbooking.api.dto.OnboardMaidRequest;
import com.example.maidbooking.application.DaySlotService;
import com.example.maidbooking.application.MaidSearchService;
import com.example.maidbooking.application.MaidService;
import com.example.maidbooking.domain.discovery.DaySearchCriteria;
import com.example.maidbooking.domain.discovery.MaidSearchCriteria;
import com.example.maidbooking.domain.discovery.TimeOfDay;
import com.example.maidbooking.domain.maid.Gender;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.maid.TimeSlot;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/maids")
@Access(Access.Level.PUBLIC)
public class MaidController {

    private final MaidService maidService;
    private final MaidSearchService searchService;
    private final DaySlotService daySlots;
    private final AuditTrail audit;

    public MaidController(MaidService maidService, MaidSearchService searchService, DaySlotService daySlots,
                          AuditTrail audit) {
        this.maidService = maidService;
        this.searchService = searchService;
        this.daySlots = daySlots;
        this.audit = audit;
    }

    @Access(Access.Level.ADMIN)
    @Area(AdminArea.PROFESSIONALS)
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MaidResponse onboard(@Valid @RequestBody OnboardMaidRequest request,
                                @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        Maid maid = maidService.onboard(request.toCommand());
        audit.record(me, "PROFESSIONAL_ONBOARDED", "maid", maid.id());
        return MaidResponse.forOwner(maid);
    }

    @GetMapping
    public List<MaidResponse> list() {
        return maidService.list().stream().map(MaidResponse::from).toList();
    }

    @GetMapping("/{maidId}")
    public MaidResponse get(@PathVariable String maidId) {
        return MaidResponse.from(maidService.get(maidId));
    }

    /**
     * With {@code city} (a catalogue id): everyone in the city, those from {@code locality} (optional) first.
     * Without it, {@code locality} is required and only that area is searched.
     */
    @GetMapping("/search")
    public List<MaidSearchResultResponse> search(
            @RequestParam(required = false) String city,
            @RequestParam(required = false) String locality,
            @RequestParam Skill service,
            @RequestParam @DateTimeFormat(iso = ISO.DATE_TIME) OffsetDateTime start,
            @RequestParam @DateTimeFormat(iso = ISO.DATE_TIME) OffsetDateTime end,
            @RequestParam(required = false) Double minRating,
            @RequestParam(required = false) BigDecimal maxPrice,
            @RequestParam(required = false) Set<Skill> skills,
            @RequestParam(required = false) Gender gender) {
        MaidSearchCriteria criteria = new MaidSearchCriteria(locality, service,
                TimeSlot.of(start.toInstant(), end.toInstant()), minRating, maxPrice, skills, gender, city);
        return searchService.search(criteria).stream().map(MaidSearchResultResponse::from).toList();
    }

    @GetMapping("/{maidId}/availability")
    public AvailabilityResponse availability(
            @PathVariable String maidId,
            @RequestParam @DateTimeFormat(iso = ISO.DATE_TIME) OffsetDateTime start,
            @RequestParam @DateTimeFormat(iso = ISO.DATE_TIME) OffsetDateTime end) {
        TimeSlot slot = TimeSlot.of(start.toInstant(), end.toInstant());
        return new AvailabilityResponse(maidId, slot.start(), slot.end(), maidService.isAvailable(maidId, slot));
    }

    /**
     * Who can come on this date: maids with at least one open 60-minute visit (hourly, 07:00-21:00 local),
     * earliest open visit first. {@code maxPrice} is per visit for the service. Where: {@code city} and an
     * optional {@code locality} ranked first, or {@code locality} alone (exactly that area), as in /search.
     */
    @GetMapping("/search/day")
    public List<DaySearchResultResponse> searchDay(
            @RequestParam(required = false) String city,
            @RequestParam(required = false) String locality,
            @RequestParam Skill service,
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate date,
            @RequestParam(required = false) TimeOfDay timeOfDay,
            @RequestParam(required = false) Double minRating,
            @RequestParam(required = false) BigDecimal maxPrice) {
        return daySlots.search(new DaySearchCriteria(locality, service, date, timeOfDay, minRating, maxPrice, city))
                .stream().map(DaySearchResultResponse::from).toList();
    }

    /** Their open visits on the date, for the service, with the price of one visit. An hour unless asked. */
    @GetMapping("/{maidId}/slots")
    public DaySlotsResponse slots(
            @PathVariable String maidId,
            @RequestParam Skill service,
            @RequestParam @DateTimeFormat(iso = ISO.DATE) LocalDate date,
            @RequestParam(required = false) Integer durationMinutes) {
        return DaySlotsResponse.from(daySlots.openSlots(maidId, service, date, durationMinutes));
    }
}
