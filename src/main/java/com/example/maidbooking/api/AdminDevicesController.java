package com.example.maidbooking.api;

import com.example.maidbooking.application.Principal;
import com.example.maidbooking.application.SignedInDevices;
import com.example.maidbooking.domain.admin.AdminArea;
import com.example.maidbooking.domain.shared.UnauthorizedException;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * An account's signed-in devices in the admin portal (a customer's or a professional's, by account id), and signing
 * one out. Each device is an open session with what the app last said about the phone; the session's token or full id
 * never leaves the server.
 */
@RestController
@RequestMapping("/api/v1/admin/accounts/{accountId}/devices")
@Access(Access.Level.ADMIN)
public class AdminDevicesController {

    private final SignedInDevices devices;

    public AdminDevicesController(SignedInDevices devices) {
        this.devices = devices;
    }

    /** Most recently used first. */
    @GetMapping
    public List<SignedInDevices.Device> list(@PathVariable String accountId) {
        return devices.of(accountId);
    }

    /** Signs that device out at once (its next request gets 401 SESSION_ENDED); answers with the devices left. */
    @Area(AdminArea.CUSTOMERS)
    @PostMapping("/{deviceId}/sign-out")
    public List<SignedInDevices.Device> signOut(@PathVariable String accountId, @PathVariable String deviceId,
                                                @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false)
                                                Principal me) {
        if (me == null) {
            throw new UnauthorizedException("Sign in to continue", "SIGN_IN_REQUIRED");
        }
        return devices.signOut(me, accountId, deviceId);
    }
}
