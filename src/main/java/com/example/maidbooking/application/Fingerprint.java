package com.example.maidbooking.application;

import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.TreeMap;

/**
 * What makes two requests "the same request" for an Idempotency-Key: the parts written out in one canonical form,
 * so equal requests always match. Amounts compare by value ({@code 54.6} and {@code 54.60} are the same), maps by
 * sorted key, records field by field. Build every fingerprint with {@link #of}, never with {@code toString()}.
 */
public final class Fingerprint {

    private Fingerprint() {
    }

    public static String of(Object... parts) {
        StringJoiner joined = new StringJoiner("|");
        for (Object part : parts) {
            joined.add(canonical(part));
        }
        return joined.toString();
    }

    static String canonical(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof BigDecimal amount) {
            return amount.signum() == 0 ? "0" : amount.stripTrailingZeros().toPlainString();
        }
        if (value instanceof Optional<?> optional) {
            return optional.map(Fingerprint::canonical).orElse("null");
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, String> sorted = new TreeMap<>();
            map.forEach((k, v) -> sorted.put(canonical(k), canonical(v)));
            return sorted.toString();
        }
        if (value instanceof Collection<?> items) {
            StringJoiner list = new StringJoiner(",", "[", "]");
            items.forEach(item -> list.add(canonical(item)));
            return list.toString();
        }
        if (value instanceof Record record) {
            StringJoiner fields = new StringJoiner(",", record.getClass().getSimpleName() + "[", "]");
            for (RecordComponent component : record.getClass().getRecordComponents()) {
                fields.add(component.getName() + "=" + canonical(read(component, record)));
            }
            return fields.toString();
        }
        return value.toString();
    }

    private static Object read(RecordComponent component, Record record) {
        try {
            var accessor = component.getAccessor();
            accessor.setAccessible(true);
            return accessor.invoke(record);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Can't read " + component.getName(), e);
        }
    }
}
