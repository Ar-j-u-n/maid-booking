package com.example.maidbooking.application.port;

import com.example.maidbooking.domain.push.Device;
import java.util.List;
import java.util.Optional;

public interface DeviceRepository {

    /** Adds the device, or replaces the one with its token (the same phone, signed in again). */
    Device save(Device device);

    Optional<Device> findByToken(String token);

    List<Device> findByAccount(String accountId);

    void delete(String token);
}
