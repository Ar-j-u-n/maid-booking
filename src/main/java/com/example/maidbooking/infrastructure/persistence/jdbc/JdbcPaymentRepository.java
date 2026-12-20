package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.application.port.PaymentRepository;
import com.example.maidbooking.domain.payment.PaymentRecord;
import com.example.maidbooking.domain.payment.PaymentStatus;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;

public final class JdbcPaymentRepository implements PaymentRepository {

    private final JdbcTemplate jdbc;
    private final StorageJson json;

    public JdbcPaymentRepository(JdbcTemplate jdbc, StorageJson json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Override
    public PaymentRecord save(PaymentRecord payment) {
        jdbc.update("""
                insert into payments (id, booking_id, occurrence_id, status, created_at, data)
                values (?, ?, ?, ?, ?, ?::jsonb)
                on conflict (id) do update set status = excluded.status, data = excluded.data
                """, payment.id(), payment.bookingId(), payment.occurrenceId(), payment.status().name(),
                Timestamp.from(payment.createdAt()), json.write(payment));
        return payment;
    }

    @Override
    public Optional<PaymentRecord> findById(String id) {
        if (id == null) {
            return Optional.empty();
        }
        return jdbc.query("select data from payments where id = ?", (rs, n) -> read(rs.getString(1)), id)
                .stream().findFirst();
    }

    @Override
    public Optional<PaymentRecord> findSucceededByOccurrenceId(String occurrenceId) {
        return jdbc.query("select data from payments where occurrence_id = ? and status = ? order by created_at",
                        (rs, n) -> read(rs.getString(1)), occurrenceId, PaymentStatus.SUCCEEDED.name())
                .stream().findFirst();
    }

    @Override
    public List<PaymentRecord> findByBookingId(String bookingId) {
        return jdbc.query("select data from payments where booking_id = ? order by created_at",
                (rs, n) -> read(rs.getString(1)), bookingId);
    }

    private PaymentRecord read(String data) {
        return json.read(data, PaymentRecord.class);
    }
}
