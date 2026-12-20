package com.example.maidbooking.infrastructure.documents;

import com.example.maidbooking.application.port.DocumentStore;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Keeps documents as files in one folder that the web server never serves ({@code partner.documents-dir}). Each file
 * is named with 32 random hex characters chosen here; a key that isn't exactly that shape is refused before it
 * touches the disk, so no key can name another path. Files are readable by the server's own user only.
 */
public final class FileSystemDocumentStore implements DocumentStore {

    private static final Pattern KEY = Pattern.compile("[0-9a-f]{32}");

    private final Path folder;
    private final SecureRandom random = new SecureRandom();

    public FileSystemDocumentStore(Path folder) {
        this.folder = folder.toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.folder);
        } catch (IOException e) {
            throw new UncheckedIOException("Can't create the documents folder " + this.folder, e);
        }
    }

    @Override
    public String put(byte[] bytes) {
        byte[] name = new byte[16];
        random.nextBytes(name);
        String key = HexFormat.of().formatHex(name);
        Path file = folder.resolve(key);
        try {
            Files.write(file, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            ownerOnly(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Can't store the document", e);
        }
        return key;
    }

    @Override
    public Optional<byte[]> get(String key) {
        Path file = fileOf(key);
        if (file == null || !Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.readAllBytes(file));
        } catch (IOException e) {
            throw new UncheckedIOException("Can't read the document", e);
        }
    }

    @Override
    public void delete(String key) {
        Path file = fileOf(key);
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Can't delete the document", e);
        }
    }

    private Path fileOf(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            return null;
        }
        Path file = folder.resolve(key).normalize();
        return file.getParent().equals(folder) ? file : null;
    }

    private static void ownerOnly(Path file) {
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException | IOException ignored) {
            // Not a POSIX file system (Windows): the folder's own permissions apply.
        }
    }
}
