package com.example.maidbooking.api;

import org.springframework.web.bind.annotation.RequestAttribute;
import java.util.Map;
import java.util.Set;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import com.example.maidbooking.application.PartnerOnboardingService;
import com.example.maidbooking.application.PayoutService;
import com.example.maidbooking.domain.integrity.IntegrityAction;
import com.example.maidbooking.domain.maid.Gender;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.partner.WorkSchedule;
import com.example.maidbooking.domain.payment.IdempotencyKey;
import com.example.maidbooking.domain.shared.ValidationException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.api.dto.BookingResponse;
import com.example.maidbooking.api.dto.HandoverResponse;
import com.example.maidbooking.api.dto.EarningsResponse;
import com.example.maidbooking.api.dto.JobResponse;
import com.example.maidbooking.api.dto.MaidResponse;
import com.example.maidbooking.api.dto.PartnerSessionRequest;
import com.example.maidbooking.api.dto.ScheduleRequest;
import com.example.maidbooking.api.dto.StartVisitRequest;
import com.example.maidbooking.application.Dispatcher;
import com.example.maidbooking.application.EarningsService;
import com.example.maidbooking.application.PartnerJobService;
import com.example.maidbooking.application.PartnerService;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The partner app: the professional's sign-in, jobs, visits, earnings and working hours. */
@RestController
@RequestMapping("/api/v1")
@Access(Access.Level.PARTNER)
public class PartnerController {

    /** The professional's own view after sign-in: where their application stands, and their profile. */
    public record PartnerHomeResponse(String stage, String note, Instant appliedAt, String accountId, String mobile,
                                      MaidResponse professional) {
        static PartnerHomeResponse of(PartnerOnboardingService.Home home) {
            return new PartnerHomeResponse(home.stage().name(), home.note(), home.appliedAt(), home.account().id(),
                    home.account().mobile(), home.maid() == null ? null : MaidResponse.forOwner(home.maid()));
        }
    }

    /**
     * Joining: who they are, where ({@code city}, a catalogue id, Bengaluru when left out; {@code locality}, the
     * area), and their services, prices and hours (as in a schedule change).
     */
    public record ApplicationRequest(String name, Gender gender, String city, String locality,
                                     Integer experienceYears, List<String> languages, String bio, Set<DayOfWeek> days,
                                     LocalTime from, LocalTime to, Map<Skill, BigDecimal> services) {
        PartnerOnboardingService.Application toDomain() {
            if (days == null || from == null || to == null || services == null) {
                throw new ValidationException("days, from, to and services are required");
            }
            return new PartnerOnboardingService.Application(name, gender, locality,
                    experienceYears == null ? 0 : experienceYears, languages, bio,
                    new WorkSchedule(days, from, to, services), city);
        }
    }

    public record PayoutRequest(BigDecimal amount) {
    }

    private final PartnerService partners;
    private final PartnerJobService jobs;
    private final EarningsService earnings;
    private final PartnerOnboardingService onboarding;
    private final PayoutService payouts;
    private final BookingResponses responses;
    private final Ownership ownership;
    private final AuditTrail audit;

    public PartnerController(PartnerService partners, PartnerJobService jobs, EarningsService earnings,
                             PartnerOnboardingService onboarding, PayoutService payouts,
                             BookingResponses responses, Ownership ownership, AuditTrail audit) {
        this.onboarding = onboarding;
        this.payouts = payouts;
        this.partners = partners;
        this.jobs = jobs;
        this.earnings = earnings;
        this.responses = responses;
        this.ownership = ownership;
        this.audit = audit;
    }

    /** Signs a professional in by mobile number: 404 if no professional has it. */
    @Access(Access.Level.LEGACY)
    @PostMapping("/partners/session")
    public MaidResponse signIn(@RequestBody PartnerSessionRequest request) {
        return MaidResponse.forOwner(partners.signIn(request.mobile()));
    }

    /** Where the signed-in professional stands: not applied, waiting for review, approved, rejected or suspended. */
    @GetMapping("/partners/me")
    public PartnerHomeResponse home(@RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return PartnerHomeResponse.of(onboarding.home(me));
    }

    /** Sends an application, or a changed one while it waits or after it was turned down. */
    @PostMapping("/partners/applications")
    public PartnerHomeResponse apply(@RequestBody ApplicationRequest request,
                                     @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return PartnerHomeResponse.of(onboarding.apply(me, request.toDomain()));
    }

    /** The statement: earnings by visit, late-cancellation fees, payouts; what can be withdrawn now. */
    @GetMapping("/partners/{maidId}/payouts")
    public PayoutService.Statement statement(@PathVariable String maidId,
                                             @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.maid(me, maidId);
        return payouts.statement(maidId);
    }

    /** Sends earnings to the professional's UPI (simulated). Header Idempotency-Key required. */
    @PostMapping("/partners/{maidId}/payouts")
    @ResponseStatus(HttpStatus.CREATED)
    public PayoutService.Statement withdraw(@PathVariable String maidId, @RequestBody PayoutRequest request,
                                            @RequestHeader("Idempotency-Key") String key,
                                            @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.maid(me, maidId);
        return payouts.withdraw(me, maidId, request.amount(), new IdempotencyKey(key));
    }

    /**
     * Their paid visits and paid-then-cancelled visits, earliest first, each with their own photos of it. Unpaid holds
     * are not listed.
     */
    @GetMapping("/partners/{maidId}/jobs")
    public List<JobResponse> jobs(@PathVariable String maidId, @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.maid(me, maidId);
        return jobs.jobs(maidId).stream()
                .map(job -> JobResponse.from(job, responses.tasks(job.booking()),
                        responses.partnerPhotos(job.booking(), job.occurrence().id())))
                .toList();
    }

    /**
     * Completed visits and kept late-cancellation fees after commission, newest first. Dates are inclusive;
     * default from 30 days ago to 7 days ahead.
     */
    @GetMapping("/partners/{maidId}/earnings")
    public EarningsResponse earnings(@PathVariable String maidId,
                                     @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
                                     @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to,
                                     @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.maid(me, maidId);
        return EarningsResponse.from(earnings.earnings(maidId, from, to));
    }

    /** The professional accepts a paid booking (409 NOT_PAID, NOT_ACCEPTABLE); repeating it is harmless. */
    @PostMapping("/bookings/{bookingId}/acceptance")
    public BookingResponse accept(@PathVariable String bookingId, @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        BookingResponse response = responses.forPartner(jobs.accept(bookingId));
        audit.record(me, "JOB_ACCEPTED", "booking", bookingId);
        return response;
    }

    /**
     * The professional declines a job they haven't accepted (409 ALREADY_ACCEPTED): it is handed to the next
     * professional who can do it, or, when nobody can, withdrawn: the customer chooses a new time, a refund or Money (refunded automatically if they don't choose in time).
     * A repeat changes nothing.
     */
    @PostMapping("/bookings/{bookingId}/decline")
    public HandoverResponse decline(@PathVariable String bookingId,
                                    @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.bookingOrHandedOn(me, bookingId);
        Dispatcher.Handover handover = jobs.decline(bookingId, me == null ? null : me.maidId());
        audit.record(me, "JOB_DECLINED", "booking", bookingId);
        return responses.of(handover);
    }

    /**
     * The professional can't do a job after all, accepted or not, until a visit is under way (409 VISIT_STARTED): it
     * is handed to the next professional who can do it, or withdrawn: the customer chooses a new time, a refund or Money (refunded automatically if they don't choose in time).
     * A repeat changes nothing.
     */
    @PostMapping("/bookings/{bookingId}/release")
    public HandoverResponse release(@PathVariable String bookingId,
                                    @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.bookingOrHandedOn(me, bookingId);
        Dispatcher.Handover handover = jobs.giveUp(bookingId, me == null ? null : me.maidId());
        audit.record(me, "JOB_RELEASED", "booking", bookingId);
        return responses.of(handover);
    }

    /**
     * Starts a visit with the customer's 4-digit code, from 15 minutes before it (any time earlier once they've said
     * "I've arrived") until it ends (409 NOT_ACCEPTED, WRONG_START_CODE, TOO_EARLY, ALREADY_ENDED), once the before
     * photos are in (409 BEFORE_PHOTOS_NEEDED). Repeating it is harmless.
     */
    @Integrity(IntegrityAction.PARTNER_START)
    @PostMapping("/bookings/{bookingId}/occurrences/{occurrenceId}/start")
    public BookingResponse start(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                 @Valid @RequestBody StartVisitRequest request,
                                 @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        BookingResponse response = responses.forPartner(jobs.startVisit(bookingId, occurrenceId, request.code()));
        audit.record(me, "VISIT_STARTED", "booking", bookingId, Map.of("occurrenceId", occurrenceId));
        return response;
    }

    /** Marks a started visit done (409 NOT_STARTED; AFTER_PHOTOS_NEEDED without the after photos). Repeating it is harmless. */
    @PostMapping("/bookings/{bookingId}/occurrences/{occurrenceId}/complete")
    public BookingResponse complete(@PathVariable String bookingId, @PathVariable String occurrenceId,
                                    @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.booking(me, bookingId);
        BookingResponse response = responses.forPartner(jobs.completeVisit(bookingId, occurrenceId));
        audit.record(me, "VISIT_COMPLETED", "booking", bookingId, Map.of("occurrenceId", occurrenceId));
        return response;
    }

    /** Replaces their working days and hours, services and prices. Existing bookings stay as they are. */
    @PutMapping("/maids/{maidId}/schedule")
    public MaidResponse schedule(@PathVariable String maidId, @RequestBody ScheduleRequest request,
                                 @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        ownership.maid(me, maidId);
        MaidResponse response = MaidResponse.forOwner(partners.updateSchedule(maidId, request.toDomain()));
        audit.record(me, "SCHEDULE_CHANGED", "maid", maidId);
        return response;
    }
}
