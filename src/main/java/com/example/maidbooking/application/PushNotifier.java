package com.example.maidbooking.application;

import com.example.maidbooking.application.port.AccountRepository;
import com.example.maidbooking.application.port.DeviceRepository;
import com.example.maidbooking.application.port.PushSender;
import com.example.maidbooking.application.port.SessionRepository;
import com.example.maidbooking.domain.account.Account;
import com.example.maidbooking.domain.push.Device;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Push notifications for what live updates carry: every event that reaches an account's open apps
 * ({@link LiveUpdates}) is also pushed to that account's devices, so a professional with the app closed hears about a
 * new job, and a customer about an accepted, handed-on or cancelled booking. A push carries the same ids as the live
 * event and nothing else.
 *
 * <p>Runs on the server that published the event, once, off the caller's thread. A device gets pushes only while the
 * session that registered it is open; one whose session ended, or whose token the push service no longer knows, is
 * forgotten.
 */
public final class PushNotifier implements LiveUpdates.Sink, AutoCloseable {

    private final DeviceRepository devices;
    private final AccountRepository accounts;
    private final SessionRepository sessions;
    private final PushSender sender;
    private final Clock clock;
    private final ExecutorService sending = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "push-notifications");
        thread.setDaemon(true);
        return thread;
    });

    public PushNotifier(DeviceRepository devices, AccountRepository accounts, SessionRepository sessions,
                        PushSender sender, Clock clock) {
        this.devices = devices;
        this.accounts = accounts;
        this.sessions = sessions;
        this.sender = sender;
        this.clock = clock;
    }

    @Override
    public void published(String audience, LiveUpdates.Event event) {
        sending.execute(() -> push(audience, new PushSender.Message(event.type(), event.id())));
    }

    /** Sends now, on this thread (tests; the sink sends in the background). */
    void push(String audience, PushSender.Message message) {
        Optional<String> accountId = accountOf(audience);
        if (accountId.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        for (Device device : devices.findByAccount(accountId.get())) {
            boolean open = sessions.findById(device.sessionId()).filter(s -> s.isValidAt(now)).isPresent();
            if (!open) {
                devices.delete(device.token());
                continue;
            }
            if (sender.send(device, message) == PushSender.Result.GONE) {
                devices.delete(device.token());
            }
        }
    }

    /** "account:…" is the account itself; "maid:…" the professional's own account. */
    private Optional<String> accountOf(String audience) {
        if (audience.startsWith("account:")) {
            return Optional.of(audience.substring("account:".length()));
        }
        if (audience.startsWith("maid:")) {
            return accounts.findByMaidId(audience.substring("maid:".length())).filter(Account::isActive)
                    .map(Account::id);
        }
        return Optional.empty();
    }

    @Override
    public void close() {
        sending.shutdown();
    }
}
