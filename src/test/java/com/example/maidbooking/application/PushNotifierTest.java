package com.example.maidbooking.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.maidbooking.domain.account.ClientInfo;
import com.example.maidbooking.application.port.PushSender;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.account.Role;
import com.example.maidbooking.domain.account.Session;
import com.example.maidbooking.domain.push.Device;
import com.example.maidbooking.domain.push.DevicePlatform;
import com.example.maidbooking.infrastructure.persistence.InMemoryAccountRepository;
import com.example.maidbooking.infrastructure.persistence.InMemoryDeviceRepository;
import com.example.maidbooking.infrastructure.persistence.InMemorySessionRepository;
import com.example.maidbooking.infrastructure.push.SimulatedPushSender;
import com.example.maidbooking.support.Fixtures;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** Who a live event is pushed to: the account, or the professional's own account; never a closed session's device. */
class PushNotifierTest {

    private final Clock clock = Clock.fixed(Fixtures.NOW, ZoneOffset.UTC);
    private final InMemoryAccountRepository accounts = new InMemoryAccountRepository();
    private final InMemorySessionRepository sessions = new InMemorySessionRepository();
    private final InMemoryDeviceRepository devices = new InMemoryDeviceRepository();
    private final SimulatedPushSender sender = new SimulatedPushSender();
    private final PushNotifier notifier = new PushNotifier(devices, accounts, sessions, sender, clock);

    private Device phoneOf(Account account, String token) {
        Session session = sessions.save(Session.open(account, Fixtures.NOW, Duration.ofDays(30), ClientInfo.UNKNOWN).session());
        return devices.save(new Device(token, DevicePlatform.ANDROID, account.id(), session.id(), Fixtures.NOW));
    }

    @Test
    void aProfessionalsJobIsPushedToTheirOwnAccountsDevices() {
        Account partner = accounts.save(Account.register(Role.PARTNER, "9000000501", "pro-asha", Fixtures.NOW));
        phoneOf(partner, "partner-token-0001");

        notifier.push(LiveUpdates.maid("pro-asha"), new PushSender.Message("booking", "b-1"));

        assertThat(sender.sent()).singleElement()
                .satisfies(p -> assertThat(p.device().token()).isEqualTo("partner-token-0001"));
    }

    @Test
    void aDeviceWhoseSessionEndedIsForgottenNotPushed() {
        Account customer = accounts.save(Account.register(Role.CUSTOMER, "9000000502", null, Fixtures.NOW));
        Device phone = phoneOf(customer, "customer-token-0001");
        sessions.save(sessions.findById(phone.sessionId()).orElseThrow().revoke(Fixtures.NOW));

        notifier.push(LiveUpdates.account(customer.id()), new PushSender.Message("booking", "b-1"));

        assertThat(sender.sent()).isEmpty();
        assertThat(devices.findByToken("customer-token-0001")).isEmpty();
    }
}
