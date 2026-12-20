package com.example.maidbooking.api;

import com.example.maidbooking.application.BootstrapService;
import com.example.maidbooking.application.CatalogueService;
import com.example.maidbooking.application.HomeService;
import com.example.maidbooking.application.Principal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The server-driven customer app's screens: what it loads first (words and settings), the catalogue and the home
 * screen. See docs/SERVER_DRIVEN_API.md in the apps' repository.
 */
@RestController
@RequestMapping("/api/v1")
@Access(Access.Level.OPTIONAL)
public class AppController {

    private final BootstrapService bootstrap;
    private final CatalogueService catalogue;
    private final HomeService home;

    public AppController(BootstrapService bootstrap, CatalogueService catalogue, HomeService home) {
        this.bootstrap = bootstrap;
        this.catalogue = catalogue;
        this.home = home;
    }

    /** Public: {@code version}, the app's whole word list ({@code copy}) and {@code config}. */
    @GetMapping("/app/bootstrap")
    public BootstrapService.Bootstrap bootstrap(@RequestParam(defaultValue = "customer") String app) {
        return bootstrap.bootstrap(app);
    }

    /** Public: every category and service, priced for the city (an id, name or alias; Bengaluru when left out). */
    @GetMapping("/catalogue")
    public CatalogueService.CatalogueView catalogue(@RequestParam(required = false) String city) {
        return catalogue.view(city);
    }

    /**
     * Optional sign-in: the home screen. With a customer's token, {@code addressId} (one of theirs) sets the header
     * and city, and the Money balance shows on the wallet.
     */
    @GetMapping("/app/home")
    public HomeService.HomeView home(@RequestParam(required = false) String city,
                                     @RequestParam(required = false) String addressId,
                                     @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                     Principal me) {
        return home.home(me, city, addressId);
    }
}
