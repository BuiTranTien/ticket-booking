package com.ticketbooking.image;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;

/**
 * The image store for a public deployment (ADR 0009): uploads to the Cloudinary account that
 * {@code CLOUDINARY_URL} names. That URL carries the API secret, so it only ever comes from the
 * environment. Images stored locally before keep their URLs.
 */
final class CloudinaryImageStore implements ImageStore {

    private static final String FOLDER = "ticket-booking/events";

    private final Cloudinary cloudinary;

    CloudinaryImageStore(String cloudinaryUrl) {
        this.cloudinary = new Cloudinary(cloudinaryUrl);
    }

    @Override
    public String store(UploadedImage image) {
        try {
            Map<?, ?> uploaded = cloudinary.uploader().upload(image.bytes(),
                    ObjectUtils.asMap("folder", FOLDER, "resource_type", "image"));
            return (String) uploaded.get("secure_url");
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot upload the image to Cloudinary", e);
        }
    }
}
