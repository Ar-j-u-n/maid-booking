package com.example.maidbooking.domain.integrity;

import java.util.EnumMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * How strictly each {@link IntegrityAction} checks the phone ({@code integrity.actions} in application.yml). An
 * action that isn't named is {@link IntegrityMode#OFF}, so the default everywhere is off.
 */
public final class IntegrityPolicy {

    private final Map<IntegrityAction, IntegrityMode> modes;

    public IntegrityPolicy(Map<IntegrityAction, IntegrityMode> modes) {
        this.modes = modes.isEmpty() ? new EnumMap<>(IntegrityAction.class) : new EnumMap<>(modes);
    }

    /**
     * Reads the settings' words, {@code partner-arrived: "record"}. An unknown action or mode is an error, so a typo
     * can't quietly leave a check off.
     */
    public static IntegrityPolicy parse(Map<String, String> settings) {
        Map<IntegrityAction, IntegrityMode> modes = new EnumMap<>(IntegrityAction.class);
        if (settings != null) {
            settings.forEach((key, mode) -> modes.put(IntegrityAction.byKey(key).orElseThrow(() ->
                    new IllegalArgumentException("Unknown integrity action '" + key + "'")), IntegrityMode.parse(mode)));
        }
        return new IntegrityPolicy(modes);
    }

    public IntegrityMode modeFor(IntegrityAction action) {
        return modes.getOrDefault(action, IntegrityMode.OFF);
    }

    /** Whether any action refuses requests. */
    public boolean blocksAnything() {
        return modes.containsValue(IntegrityMode.BLOCK);
    }

    /** {@code partner-arrived=record, ...}: the actions that aren't off, for the start-up log. */
    @Override
    public String toString() {
        String on = modes.entrySet().stream().filter(e -> e.getValue() != IntegrityMode.OFF)
                .map(e -> e.getKey().key() + "=" + e.getValue().key()).collect(Collectors.joining(", "));
        return on.isEmpty() ? "all off" : on;
    }
}
