package com.example.maidbooking.infrastructure.content;

import com.example.maidbooking.application.port.ContentSource;
import com.example.maidbooking.domain.catalogue.Catalogue;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Reads the content files on the classpath: {@code content/catalogue.json} and {@code content/copy/<app>.en.json}.
 * Each is read once and kept; a broken catalogue fails at the first read with the reason.
 */
public final class ClasspathContentSource implements ContentSource {

    private static final Pattern APP = Pattern.compile("[a-z][a-z0-9-]{0,30}");

    private final ObjectMapper mapper = new ObjectMapper()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private final String catalogueResource;
    private final String copyFolder;
    private volatile Catalogue catalogue;
    private final Map<String, Optional<Map<String, Object>>> copies = new ConcurrentHashMap<>();

    /** The standard places: {@code content/catalogue.json}, {@code content/copy/}. */
    public ClasspathContentSource() {
        this("content/catalogue.json", "content/copy/");
    }

    public ClasspathContentSource(String catalogueResource, String copyFolder) {
        this.catalogueResource = catalogueResource;
        this.copyFolder = copyFolder.endsWith("/") ? copyFolder : copyFolder + "/";
    }

    @Override
    public Catalogue catalogue() {
        Catalogue loaded = catalogue;
        if (loaded == null) {
            synchronized (this) {
                if (catalogue == null) {
                    catalogue = read(catalogueResource, new TypeReference<Catalogue>() { })
                            .orElseThrow(() -> new IllegalStateException("Missing " + catalogueResource));
                }
                loaded = catalogue;
            }
        }
        return loaded;
    }

    @Override
    public Optional<Map<String, Object>> copy(String app) {
        if (app == null || !APP.matcher(app).matches()) {
            return Optional.empty();
        }
        return copies.computeIfAbsent(app, name -> read(copyFolder + name + ".en.json",
                new TypeReference<LinkedHashMap<String, Object>>() { })
                .map(Collections::unmodifiableMap));
    }

    private <T> Optional<T> read(String resource, TypeReference<? extends T> type) {
        ClassLoader loader = ClasspathContentSource.class.getClassLoader();
        try (InputStream in = loader.getResourceAsStream(resource)) {
            if (in == null) {
                return Optional.empty();
            }
            return Optional.of(mapper.readValue(in, type));
        } catch (IOException e) {
            throw new IllegalStateException("Could not read " + resource + ": " + e.getMessage(), e);
        }
    }
}
