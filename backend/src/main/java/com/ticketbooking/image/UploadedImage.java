package com.ticketbooking.image;

import com.ticketbooking.shared.web.BadRequest;
import java.util.Arrays;

/**
 * An Event image as uploaded (ADR 0009): a JPEG, PNG or WebP of at most {@link #MAX_BYTES} bytes
 * (5 MB). The type is read from the file's own first bytes, never from its name or declared
 * content type, so a file of any other kind is refused whatever it claims to be.
 */
public record UploadedImage(byte[] bytes, Type type) {

    public static final int MAX_BYTES = 5 * 1024 * 1024;
    public static final String TOO_LARGE = "The image is larger than 5 MB.";

    public UploadedImage {
        bytes = bytes.clone();
    }

    /** The image in {@code bytes}, or a {@link BadRequest} saying why the store does not accept it. */
    public static UploadedImage of(byte[] bytes) {
        if (bytes.length == 0) {
            throw new BadRequest("The image file is empty.");
        }
        if (bytes.length > MAX_BYTES) {
            throw new BadRequest(TOO_LARGE);
        }
        return Arrays.stream(Type.values())
                .filter(type -> type.matches(bytes))
                .findFirst()
                .map(type -> new UploadedImage(bytes, type))
                .orElseThrow(() -> new BadRequest("The image must be a JPEG, PNG or WebP file."));
    }

    @Override
    public byte[] bytes() {
        return bytes.clone();
    }

    /** The accepted image types, recognised by their file signatures. */
    public enum Type {
        JPEG("jpg", new int[] {0xFF, 0xD8, 0xFF}),
        PNG("png", new int[] {0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}),
        /** A RIFF container whose form type, at offset 8, is WEBP. */
        WEBP("webp", new int[] {'R', 'I', 'F', 'F'}, 8, new int[] {'W', 'E', 'B', 'P'});

        private final String extension;
        private final int[] signature;
        private final int formOffset;
        private final int[] form;

        Type(String extension, int[] signature) {
            this(extension, signature, 0, new int[0]);
        }

        Type(String extension, int[] signature, int formOffset, int[] form) {
            this.extension = extension;
            this.signature = signature;
            this.formOffset = formOffset;
            this.form = form;
        }

        public String extension() {
            return extension;
        }

        boolean matches(byte[] bytes) {
            return startsWith(bytes, 0, signature) && startsWith(bytes, formOffset, form);
        }

        private static boolean startsWith(byte[] bytes, int offset, int[] expected) {
            if (bytes.length < offset + expected.length) {
                return false;
            }
            for (int i = 0; i < expected.length; i++) {
                if ((bytes[offset + i] & 0xFF) != expected[i]) {
                    return false;
                }
            }
            return true;
        }
    }
}
