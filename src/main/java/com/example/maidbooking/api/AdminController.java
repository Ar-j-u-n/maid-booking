package com.example.maidbooking.api;

import com.example.maidbooking.domain.admin.AdminArea;
import com.example.maidbooking.api.dto.AccountResponse;
import com.example.maidbooking.api.dto.BookingResponse;
import com.example.maidbooking.api.dto.CancellationResponse;
import com.example.maidbooking.api.dto.MaidResponse;
import com.example.maidbooking.api.dto.WalletResponse;
import com.example.maidbooking.application.AccountService;
import com.example.maidbooking.application.AdminService;
import com.example.maidbooking.application.AuditTrail;
import com.example.maidbooking.application.BookingService;
import com.example.maidbooking.application.Labels;
import com.example.maidbooking.application.PartnerService;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.WalletService;
import com.example.maidbooking.domain.account.AccountStatus;
import com.example.maidbooking.domain.account.AuditEntry;
import com.example.maidbooking.domain.booking.BookingStatus;
import com.example.maidbooking.domain.cancellation.CancellationScope;
import com.example.maidbooking.domain.maid.PartnerStatus;
import com.example.maidbooking.domain.payment.RefundDestination;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The admin portal's routes. {@link AuthInterceptor} lets only a signed-in admin through, whatever
 * {@code auth.enforce} says. Wallet reads and adjustments are in {@link WalletController}; rule sets in
 * {@link RulesController}.
 */
@RestController
@RequestMapping("/api/v1/admin")
@Access(Access.Level.ADMIN)
public class AdminController {

    public record StatusRequest(String status, String reason) {
    }

    public record DeleteRequest(String confirm, String reason) {
    }

    public record CustomerEdit(String name, String email) {
    }

    public record NoteRequest(String note) {
    }

    public record CancelRequest(CancellationScope scope, String occurrenceId, RefundDestination refundTo,
                                String reason) {
    }

    public record ReassignRequest(String maidId, String reason) {
    }

    public record PartnerDetailResponse(AdminService.PartnerRow summary, MaidResponse profile,
                                        AccountResponse account, List<AdminService.BookingRow> jobs) {
    }

    public record CustomerDetailResponse(AdminService.CustomerRow summary, AccountResponse account,
                                         WalletResponse wallet, List<AdminService.BookingRow> bookings) {
    }

    public record BookingDetailResponse(BookingResponse booking, String customerName, String customerMobile,
                                        List<AuditEntry> history) {
    }

    private final AuditTrail audit;
    private final AdminService admin;
    private final AccountService accounts;
    private final PartnerService partners;
    private final WalletService wallets;
    private final AccountResponses accountResponses;
    private final BookingResponses bookingResponses;
    private final BookingService bookings;

    public AdminController(AuditTrail audit, AdminService admin, AccountService accounts, PartnerService partners,
                           WalletService wallets, AccountResponses accountResponses,
                           BookingResponses bookingResponses, BookingService bookings) {
        this.audit = audit;
        this.admin = admin;
        this.accounts = accounts;
        this.partners = partners;
        this.wallets = wallets;
        this.accountResponses = accountResponses;
        this.bookingResponses = bookingResponses;
        this.bookings = bookings;
    }

    /**
     * One audit line as the portal shows it: the entry's own fields, plus {@code reference} when it is about a
     * booking, so staff and customers name a booking the same way.
     */
    public record AuditLine(@JsonUnwrapped AuditEntry entry, String reference) {
        static AuditLine of(AuditEntry entry) {
            return new AuditLine(entry, "booking".equals(entry.targetType()) && entry.targetId() != null
                    ? Labels.reference(entry.targetId()) : null);
        }
    }

    /** Newest first. Narrow by {@code targetId} (a booking, professional or account) or {@code actorId}. */
    @GetMapping("/audit")
    public List<AuditLine> audit(@RequestParam(defaultValue = "100") int limit,
                                 @RequestParam(required = false) String targetId,
                                 @RequestParam(required = false) String actorId) {
        return audit.recent(limit, targetId, actorId).stream().map(AuditLine::of).toList();
    }

    @GetMapping("/dashboard")
    public AdminService.Dashboard dashboard() {
        return admin.dashboard();
    }

    // ---- Professionals ---------------------------------------------------------------------------------------

    /** Optional filters: {@code status}, {@code q} (name, number, area or id) and {@code city} (a catalogue id). */
    @GetMapping("/partners")
    public List<AdminService.PartnerRow> partners(@RequestParam(required = false) PartnerStatus status,
                                                  @RequestParam(required = false) String q,
                                                  @RequestParam(required = false) String city) {
        return admin.partners(status, q, city);
    }

    @GetMapping("/partners/{maidId}")
    public PartnerDetailResponse partner(@PathVariable String maidId) {
        return partnerResponse(admin.partner(maidId));
    }

    /** Body: any of name, city (a catalogue id), locality (the area), bio, languages, experienceYears. */
    @Area(AdminArea.PROFESSIONALS)
    @PatchMapping("/partners/{maidId}")
    public PartnerDetailResponse editPartner(@PathVariable String maidId, @RequestBody AdminService.PartnerEdit edit,
                                             @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                             Principal me) {
        return partnerResponse(admin.editPartner(require(me), maidId, edit));
    }

    /** Body: {"status": "APPROVED" | "REJECTED" | "SUSPENDED", "reason": "..."}. */
    @Area(AdminArea.PROFESSIONALS)
    @PostMapping("/partners/{maidId}/status")
    public PartnerDetailResponse partnerStatus(@PathVariable String maidId, @RequestBody StatusRequest request,
                                               @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                               Principal me) {
        PartnerStatus status = parse(PartnerStatus.class, request.status());
        return partnerResponse(admin.setPartnerStatus(require(me), maidId, status, request.reason()));
    }

    @GetMapping("/partners/{maidId}/deletion")
    public AccountService.DeletionCheck partnerDeletion(@PathVariable String maidId) {
        return admin.partnerDeletionCheck(maidId);
    }

    /** Body: {"confirm": "DELETE", "reason": "..."}. */
    @Area(AdminArea.PROFESSIONALS)
    @DeleteMapping("/partners/{maidId}")
    public PartnerDetailResponse deletePartner(@PathVariable String maidId, @RequestBody DeleteRequest request,
                                               @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                               Principal me) {
        return partnerResponse(admin.deletePartner(require(me), maidId, request.confirm(), request.reason()));
    }

    // ---- Customers and accounts ------------------------------------------------------------------------------

    @GetMapping("/customers")
    public List<AdminService.CustomerRow> customers(@RequestParam(required = false) String q) {
        return admin.customers(q);
    }

    @GetMapping("/customers/{accountId}")
    public CustomerDetailResponse customer(@PathVariable String accountId) {
        return customerResponse(admin.customer(accountId));
    }

    @Area(AdminArea.CUSTOMERS)
    @PatchMapping("/customers/{accountId}")
    public CustomerDetailResponse editCustomer(@PathVariable String accountId, @RequestBody CustomerEdit edit,
                                               @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                               Principal me) {
        return customerResponse(admin.editCustomer(require(me), accountId, edit.name(), edit.email()));
    }

    /** Body: {"status": "ACTIVE" | "SUSPENDED", "reason": "..."}. Suspending signs the account out. */
    @Area(AdminArea.CUSTOMERS)
    @PostMapping("/accounts/{accountId}/status")
    public AccountResponse accountStatus(@PathVariable String accountId, @RequestBody StatusRequest request,
                                         @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                         Principal me) {
        AccountStatus status = parse(AccountStatus.class, request.status());
        return accountResponses.of(admin.setAccountStatus(require(me), accountId, status, request.reason()));
    }

    @GetMapping("/accounts/{accountId}/deletion")
    public AccountService.DeletionCheck accountDeletion(@PathVariable String accountId) {
        return accounts.deletionCheck(accountId);
    }

    /** Body: {"confirm": "DELETE", "reason": "..."}. */
    @Area(AdminArea.CUSTOMERS)
    @DeleteMapping("/accounts/{accountId}")
    public AccountResponse deleteAccount(@PathVariable String accountId, @RequestBody DeleteRequest request,
                                         @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                         Principal me) {
        return accountResponses.of(accounts.delete(require(me), accountId, request.confirm(), request.reason()));
    }

    // ---- Bookings --------------------------------------------------------------------------------------------

    @GetMapping("/bookings")
    public List<AdminService.BookingRow> bookings(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
            @RequestParam(required = false) BookingStatus status) {
        return admin.bookings(q, day, status);
    }

    @GetMapping("/bookings/{bookingId}")
    public BookingDetailResponse booking(@PathVariable String bookingId) {
        return bookingResponse(bookingId, admin.history(bookingId));
    }

    @Area(AdminArea.BOOKING_NOTES)
    @PostMapping("/bookings/{bookingId}/notes")
    public BookingDetailResponse note(@PathVariable String bookingId, @RequestBody NoteRequest request,
                                      @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                      Principal me) {
        return bookingResponse(bookingId, admin.addNote(require(me), bookingId, request.note()));
    }

    /** Cancels for the customer under the booking's own refund rules; a reason is required. */
    @Area(AdminArea.BOOKING_CANCELLATIONS)
    @PostMapping("/bookings/{bookingId}/cancellations")
    public CancellationResponse cancel(@PathVariable String bookingId, @RequestBody CancelRequest request,
                                       @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                       Principal me) {
        return bookingResponses.of(admin.cancelBooking(require(me), bookingId, request.scope(),
                request.occurrenceId(), request.refundTo(), request.reason()));
    }

    /** Moves the booking to another professional who is free; she has to accept it. */
    @Area(AdminArea.BOOKINGS)
    @PostMapping("/bookings/{bookingId}/reassignment")
    public BookingDetailResponse reassign(@PathVariable String bookingId, @RequestBody ReassignRequest request,
                                          @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                          Principal me) {
        admin.reassign(require(me), bookingId, request.maidId(), request.reason());
        return bookingResponse(bookingId, admin.history(bookingId));
    }

    // ---- Helpers ---------------------------------------------------------------------------------------------

    private PartnerDetailResponse partnerResponse(AdminService.PartnerDetail detail) {
        return new PartnerDetailResponse(detail.row(), MaidResponse.forOwner(detail.maid()),
                detail.account() == null ? null : accountResponses.of(detail.account()), detail.jobs());
    }

    private CustomerDetailResponse customerResponse(AdminService.CustomerDetail detail) {
        return new CustomerDetailResponse(detail.row(), accountResponses.of(detail.account()),
                WalletResponse.from(detail.wallet(), wallets.rules()), detail.bookings());
    }

    private BookingDetailResponse bookingResponse(String bookingId, List<AuditEntry> history) {
        BookingResponse booking = bookingResponses.forAdmin(bookings.get(bookingId));
        String name = booking.customer() != null && booking.customer().name() != null
                && !booking.customer().name().isBlank() ? booking.customer().name() : null;
        String mobile = booking.customer() == null ? null : booking.customer().mobile();
        if (name == null || mobile == null) {
            try {
                AccountResponse account = accountResponses.of(accounts.get(booking.customerId()));
                name = name == null ? account.name() : name;
                mobile = mobile == null ? account.mobile() : mobile;
            } catch (RuntimeException notAnAccount) {
                // A legacy customer id without an account: nothing more to show.
            }
        }
        return new BookingDetailResponse(booking, name, mobile, history);
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value) {
        try {
            return value == null ? null : Enum.valueOf(type, value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Principal require(Principal me) {
        if (me == null) {
            throw new UnauthorizedException("Sign in as an admin to continue", "SIGN_IN_REQUIRED");
        }
        return me;
    }
}
