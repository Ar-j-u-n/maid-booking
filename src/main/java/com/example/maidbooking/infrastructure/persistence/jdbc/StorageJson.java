package com.example.maidbooking.infrastructure.persistence.jdbc;

import com.example.maidbooking.domain.maid.AvailabilityWindow;
import com.fasterxml.jackson.annotation.JsonAutoDetect;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * How domain records are written to and read from JSONB columns.
 *
 * <p>Only record fields are stored (never derived methods such as {@code isActive()}), so a stored document
 * is exactly the record's components, and reading it back runs the record's own validation. The domain stays
 * free of Jackson: the one piece of mapping it needs (which kind of availability window) is a mix-in here.
 */
public final class StorageJson {

    private final ObjectMapper mapper;

    public StorageJson() {
        this.mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .registerModule(new Jdk8Module())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .setVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.NONE)
                .setVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY)
                .setVisibility(PropertyAccessor.CREATOR, JsonAutoDetect.Visibility.ANY)
                .addMixIn(AvailabilityWindow.class, AvailabilityWindowMixIn.class);
    }

    public String write(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not store " + value.getClass().getSimpleName(), e);
        }
    }

    public <T> T read(String json, Class<T> type) {
        return read(json, mapper.constructType(type));
    }

    public <T> T read(String json, JavaType type) {
        try {
            return mapper.readValue(json, type);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not read a stored " + type.getRawClass().getSimpleName(), e);
        }
    }

    public JavaType type(Class<?> type) {
        return mapper.constructType(type);
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({
            @JsonSubTypes.Type(value = AvailabilityWindow.Weekly.class, name = "WEEKLY"),
            @JsonSubTypes.Type(value = AvailabilityWindow.OneOff.class, name = "ONE_OFF")})
    private interface AvailabilityWindowMixIn {
    }
}
