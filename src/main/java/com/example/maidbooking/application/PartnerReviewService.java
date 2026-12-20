package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.DocumentStore;
import com.example.maidbooking.application.port.MaidRepository;
import com.example.maidbooking.application.port.PayoutAccountRepository;
import com.example.maidbooking.application.port.ReviewPapersRepository;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.maid.Maid;
import com.example.maidbooking.domain.maid.PartnerStatus;
import com.example.maidbooking.domain.partner.PayoutAccount;
import com.example.maidbooking.domain.partner.ReviewPapers;
import com.example.maidbooking.domain.partner.WorkSchedule;
import com.example.maidbooking.domain.shared.ConflictException;
import com.example.maidbooking.domain.shared.NotFoundException;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import com.example.maidbooking.domain.shared.ValidationException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * What a professional sends for review besides their application (an ID photo and up to two references), and the
 * admin's side of reviewing them; also where payouts go (their UPI ID), and an admin changing their hours and prices.
 *
 * <p>The ID photo is checked by its own bytes, never by its name or the type the app claims: only JPEG and PNG, from
 * {@value #MIN_PHOTO_BYTES} bytes to {@value #MAX_PHOTO_BYTES}. It is stored under a random name in the
 * {@link DocumentStore}, outside anything served to the web, and only admins who review professionals can read it
 * (each look is in the audit log). Papers can be changed while the application waits or after it was turned down.
 */
public final class PartnerReviewService {

    public static final int MAX_PHOTO_BYTES = 5 * 1024 * 1024;
    public static final int MIN_PHOTO_BYTES = 100;

    /** The papers as their owner and admins see them; never the file's storage name. */
    public record PapersView(IdPhotoView idPhoto, List<ReviewPapers.Reference> references, boolean canChange,
                             int maxReferences) {
    }

    public record IdPhotoView(String contentType, long size, Instant uploadedAt) {
    }

    /** What an admin reviewing a professional sees: the papers and where payouts go. */
    public record AdminPapersView(IdPhotoView idPhoto, List<ReviewPapers.Reference> references, String upiId) {
    }

    /** A stored photo, ready to send. */
    public record Photo(byte[] bytes, String contentType) {
    }

    private final AccountRepository accounts;
    private final MaidRepository maids;
    private final ReviewPapersRepository papers;
    private final PayoutAccountRepository payoutAccounts;
    private final DocumentStore documents;
    private final PartnerService partners;
    private final LiveUpdates live;
    private final AuditTrail audit;
    private final Clock clock;

    public PartnerReviewService(AccountRepository accounts, MaidRepository maids, ReviewPapersRepository papers,
                                PayoutAccountRepository payoutAccounts, DocumentStore documents,
                                PartnerService partners, LiveUpdates live, AuditTrail audit, Clock clock) {
        this.accounts = accounts;
        this.maids = maids;
        this.papers = papers;
        this.payoutAccounts = payoutAccounts;
        this.documents = documents;
        this.partners = partners;
        this.live = live;
        this.audit = audit;
        this.clock = clock;
    }

    // ---- The professional's own papers ----------------------------------------------------------------------

    public PapersView papers(Principal me) {
        Maid maid = ownMaid(me);
        return view(papersOf(maid.id()), changeable(maid));
    }

    /** Replaces the ID photo. {@code bytes} must be a JPEG or PNG image within the size limits. */
    public PapersView uploadIdPhoto(Principal me, byte[] bytes) {
        Maid maid = ownMaid(me);
        requireChangeable(maid);
        String type = imageType(bytes);
        Instant now = clock.instant();
        ReviewPapers before = papersOf(maid.id());
        String key = documents.put(bytes);
        ReviewPapers after = papers.save(before.withIdPhoto(new ReviewPapers.IdPhoto(key, type, bytes.length, now), now));
        if (before.idPhoto() != null) {
            documents.delete(before.idPhoto().storageKey());
        }
        audit.record(me, "PARTNER_ID_PHOTO_ADDED", "maid", maid.id(), Map.of("type", type));
        return view(after, true);
    }

    /** Replaces the references: none, one or two people, each with a name and a mobile number. */
    public PapersView setReferences(Principal me, List<ReviewPapers.Reference> references) {
        Maid maid = ownMaid(me);
        requireChangeable(maid);
        if (references != null && references.stream().anyMatch(r -> maid.hasMobile(r.mobile()))) {
            throw ValidationException.field("references", "A reference has to be someone else, not your own number");
        }
        ReviewPapers after = papers.save(papersOf(maid.id()).withReferences(references, clock.instant()));
        audit.record(me, "PARTNER_REFERENCES_CHANGED", "maid", maid.id(),
                Map.of("count", String.valueOf(after.references().size())));
        return view(after, true);
    }

    // ---- Where payouts go -----------------------------------------------------------------------------------

    /** The professional's UPI ID, or null if they haven't added one. */
    public String upiId(String maidId) {
        return payoutAccounts.findByMaid(maidId).map(PayoutAccount::upiId).orElse(null);
    }

    public String setUpiId(Principal me, String maidId, String upiId) {
        PayoutAccount saved = payoutAccounts.save(new PayoutAccount(maidId, upiId, clock.instant()));
        audit.record(me, "PAYOUT_UPI_CHANGED", "maid", maidId);
        return saved.upiId();
    }

    // ---- Admins ---------------------------------------------------------------------------------------------

    public AdminPapersView adminPapers(String maidId) {
        requireMaid(maidId);
        PapersView view = view(papersOf(maidId), false);
        return new AdminPapersView(view.idPhoto(), view.references(), upiId(maidId));
    }

    /** The ID photo's bytes for an admin to look at; every look is recorded. */
    public Photo idPhoto(Principal admin, String maidId) {
        requireMaid(maidId);
        ReviewPapers.IdPhoto photo = papersOf(maidId).idPhoto();
        if (photo == null) {
            throw NotFoundException.withCode("This professional hasn't added an ID photo", "NO_ID_PHOTO");
        }
        byte[] bytes = documents.get(photo.storageKey())
                .orElseThrow(() -> NotFoundException.withCode("The ID photo's file is missing", "NO_ID_PHOTO"));
        audit.record(admin, "PARTNER_ID_PHOTO_VIEWED", "maid", maidId);
        return new Photo(bytes, photo.contentType());
    }

    /**
     * An admin changes a professional's days, hours, prices and boosts, under the same rules as the partner app. The
     * reason goes in the audit log, and the professional's app reloads their profile at once.
     */
    public Maid changeSchedule(Principal admin, String maidId, WorkSchedule schedule, String reason) {
        if (reason == null || reason.isBlank()) {
            throw ValidationException.field("reason", "Say why you're changing their hours or prices");
        }
        requireMaid(maidId);
        Maid saved = partners.updateSchedule(maidId, schedule);
        audit.record(admin, "SCHEDULE_CHANGED", "maid", maidId, Map.of("reason", reason.strip()));
        live.publish(List.of(LiveUpdates.maid(maidId)), new LiveUpdates.Event("profile", maidId));
        return saved;
    }

    // ---- Helpers --------------------------------------------------------------------------------------------

    /** "image/jpeg" or "image/png", read from the first bytes; anything else is refused. */
    static String imageType(byte[] bytes) {
        if (bytes == null || bytes.length < MIN_PHOTO_BYTES) {
            throw ValidationException.field("photo", "Choose a photo of your ID");
        }
        if (bytes.length > MAX_PHOTO_BYTES) {
            throw ValidationException.field("photo", "Choose a photo under 5 MB");
        }
        String type = ImageBytes.typeOf(bytes);
        if (type == null) {
            throw ValidationException.field("photo", "Choose a JPEG or PNG photo");
        }
        return type;
    }

    private PapersView view(ReviewPapers p, boolean canChange) {
        IdPhotoView photo = p.idPhoto() == null ? null
                : new IdPhotoView(p.idPhoto().contentType(), p.idPhoto().size(), p.idPhoto().uploadedAt());
        return new PapersView(photo, p.references(), canChange, ReviewPapers.MAX_REFERENCES);
    }

    private ReviewPapers papersOf(String maidId) {
        return papers.findByMaid(maidId).orElseGet(() -> ReviewPapers.none(maidId));
    }

    private static boolean changeable(Maid maid) {
        return maid.status() == PartnerStatus.APPLIED || maid.status() == PartnerStatus.REJECTED;
    }

    private static void requireChangeable(Maid maid) {
        if (!changeable(maid)) {
            throw new ConflictException("Your documents have been reviewed: contact support to change them",
                    "PAPERS_LOCKED");
        }
    }

    private Maid ownMaid(Principal me) {
        if (me == null) {
            throw new UnauthorizedException("Sign in to continue", "SIGN_IN_REQUIRED");
        }
        me.require(Role.PARTNER);
        Account account = accounts.findById(me.accountId())
                .orElseThrow(() -> new NotFoundException("Account", me.accountId()));
        if (account.maidId() == null) {
            throw new ConflictException("Send your application first, then add your documents", "APPLY_FIRST");
        }
        return requireMaid(account.maidId());
    }

    private Maid requireMaid(String maidId) {
        return maids.findById(maidId)
                .filter(m -> m.status() != PartnerStatus.DELETED)
                .orElseThrow(() -> NotFoundException.withCode("No professional with that id", "NOT_FOUND"));
    }
}
