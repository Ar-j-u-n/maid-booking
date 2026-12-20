package com.example.maidbooking.api;

import com.example.maidbooking.application.DeviceService;
import com.example.maidbooking.application.Principal;
import com.example.maidbooking.domain.push.DevicePlatform;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Push notifications for the signed-in app. The app sends its push token after signing in (and whenever the token
 * changes); pushes stop when the session ends, or when the app takes the token off. The token goes in the body, not
 * the path: it is a credential to message the phone and doesn't belong in access logs.
 */
@RestController
@RequestMapping("/api/v1/me/devices")
@Access(Access.Level.SIGNED_IN)
public class DeviceController {

    public record DeviceRequest(String token, DevicePlatform platform) {
    }

    public record TokenRequest(String token) {
    }

    private final DeviceService devices;

    public DeviceController(DeviceService devices) {
        this.devices = devices;
    }

    /** 204: this device now gets pushes for the signed-in account. */
    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void register(@RequestBody DeviceRequest request,
                         @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        devices.register(me, request.token(), request.platform());
    }

    /** 204 whether or not the token was registered: a token never reveals whose it is. */
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unregister(@RequestBody TokenRequest request,
                           @RequestAttribute(value = AuthInterceptor.PRINCIPAL, required = false) Principal me) {
        devices.unregister(me, request.token());
    }
}
