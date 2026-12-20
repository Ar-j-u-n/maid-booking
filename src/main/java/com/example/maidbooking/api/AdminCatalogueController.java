package com.example.maidbooking.api;

import com.example.maidbooking.domain.admin.AdminArea;
import com.example.maidbooking.application.CatalogueBook;
import com.example.maidbooking.application.CatalogueService;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.domain.catalogue.Catalogue;
import com.example.maidbooking.domain.catalogue.CatalogueItem;
import com.example.maidbooking.domain.catalogue.CatalogueVersion;
import com.example.maidbooking.domain.maid.Skill;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The catalogue for admins: every service with its base prices (hidden ones too), the pictures and skills a service
 * can use, city price factors and the version history; and changing one service or the city factors, each published
 * as the next version at once. A change names {@code baseVersion}, the version it started from: if another was
 * published since, it is refused (409 CATALOGUE_CHANGED).
 */
@RestController
@Area(AdminArea.CATALOGUE)
@Access(Access.Level.ADMIN)
public class AdminCatalogueController {

    public record SkillOption(Skill id, String name) {
    }

    public record CatalogueAdminView(int version, Instant createdAt, String note, List<Catalogue.Category> categories,
                                     List<SkillOption> skills, List<String> images, BigDecimal defaultPriceFactor,
                                     Map<String, BigDecimal> priceFactors, List<CatalogueItem> services) {
    }

    public record VersionLine(int version, Instant createdAt, String createdBy, String note) {
    }

    /** One service as the portal sends it; the id is in the path. */
    public record ServiceRequest(int baseVersion, String note, String name, String category, Skill skill, String image,
                                 String badge, String summary, List<CatalogueItem.DurationPrice> durations,
                                 int defaultMinutes, List<String> included, List<String> excluded, boolean hidden) {
    }

    public record PriceFactorsRequest(int baseVersion, String note, BigDecimal defaultPriceFactor,
                                      Map<String, BigDecimal> priceFactors) {
    }

    private final CatalogueBook book;
    private final CatalogueService catalogue;

    public AdminCatalogueController(CatalogueBook book, CatalogueService catalogue) {
        this.book = book;
        this.catalogue = catalogue;
    }

    @GetMapping("/api/v1/admin/catalogue")
    public CatalogueAdminView current() {
        return view(book.current());
    }

    /** Newest first. */
    @GetMapping("/api/v1/admin/catalogue/versions")
    public List<VersionLine> versions() {
        return book.history().stream().map(v -> new VersionLine(v.version(), v.createdAt(), v.createdBy(), v.note()))
                .toList();
    }

    @PutMapping("/api/v1/admin/catalogue/services/{id}")
    public CatalogueAdminView saveService(@PathVariable String id, @RequestBody ServiceRequest request,
                                          @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return view(book.saveService(signedIn(me), new CatalogueBook.ServiceDraft(request.baseVersion(), request.note(),
                id, request.name(), request.category(), request.skill(), request.image(), request.badge(),
                request.summary(), request.durations(), request.defaultMinutes(), request.included(),
                request.excluded(), request.hidden())));
    }

    @PutMapping("/api/v1/admin/catalogue/prices")
    public CatalogueAdminView savePrices(@RequestBody PriceFactorsRequest request,
                                         @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        return view(book.savePriceFactors(signedIn(me), request.baseVersion(), request.note(),
                request.defaultPriceFactor(), request.priceFactors()));
    }

    private CatalogueAdminView view(CatalogueVersion version) {
        Catalogue c = version.catalogue();
        List<SkillOption> skills = Arrays.stream(Skill.values()).map(s -> new SkillOption(s, catalogue.skillName(s))).toList();
        return new CatalogueAdminView(version.version(), version.createdAt(), version.note(), c.categories(), skills,
                book.images(), c.defaultPriceFactor(), c.priceFactors(), c.services());
    }

    private static Principal signedIn(Principal me) {
        if (me == null) {
            throw new UnauthorizedException("Sign in as an admin to change the catalogue", "SIGN_IN_REQUIRED");
        }
        return me;
    }
}
