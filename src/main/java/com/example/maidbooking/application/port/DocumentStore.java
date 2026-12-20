package com.example.maidbooking.application.port;

import java.util.Optional;

/**
 * Private files (professionals' ID photos), kept outside anything the server serves to the web. Files are named by
 * the store, never by the uploader, so a name can't reach outside it.
 */
public interface DocumentStore {

    /** Keeps {@code bytes} and answers the new file's key: random, never reused. */
    String put(byte[] bytes);

    /** The file's bytes, or empty if there is no such file (or the key is malformed). */
    Optional<byte[]> get(String key);

    /** Removes the file; nothing happens if it isn't there. */
    void delete(String key);
}
