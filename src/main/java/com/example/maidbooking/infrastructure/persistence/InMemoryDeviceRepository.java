package com.example.maidbooking.infrastructure.persistence;

import com.example.maidbooking.application.port.DeviceRepository;
import com.example.maidbooking.domain.push.Device;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryDeviceRepository implements DeviceRepository {

    private final Map<String, Device> byToken = new ConcurrentHashMap<>();

    @Override
    public Device save(Device device) {
        byToken.put(device.token(), device);
        return device;
    }

    @Override
    public Optional<Device> findByToken(String token) {
        return Optional.ofNullable(byToken.get(token));
    }

    @Override
    public List<Device> findByAccount(String accountId) {
        return byToken.values().stream().filter(d -> d.accountId().equals(accountId))
                .sorted(Comparator.comparing(Device::registeredAt)).toList();
    }

    @Override
    public void delete(String token) {
        byToken.remove(token);
    }
}
