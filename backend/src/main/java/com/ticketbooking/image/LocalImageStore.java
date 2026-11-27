package com.ticketbooking.image;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/**
 * The default image store (ADR 0009): files in one directory, in Docker Compose a volume that nginx
 * serves under {@code /images/}. The backend serves the same directory under the same path, for
 * development without nginx and for tests. Every image gets a new random name, so an upload never
 * replaces another file.
 */
final class LocalImageStore implements ImageStore {

    static final String URL_PATH = "/images/";

    private final Path directory;

    LocalImageStore(Path directory) {
        this.directory = directory.toAbsolutePath();
        try {
            Files.createDirectories(this.directory);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create the image directory " + this.directory, e);
        }
    }

    Path directory() {
        return directory;
    }

    @Override
    public String store(UploadedImage image) {
        String name = UUID.randomUUID() + "." + image.type().extension();
        try {
            Files.write(directory.resolve(name), image.bytes(), StandardOpenOption.CREATE_NEW);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot store the image", e);
        }
        return URL_PATH + name;
    }
}
