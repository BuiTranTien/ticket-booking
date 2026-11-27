package com.ticketbooking.image;

/**
 * Where Event images are kept (ADR 0009): a local directory that nginx serves under
 * {@code /images/} by default, or Cloudinary when {@code CLOUDINARY_URL} is set. The store is
 * picked once, at startup, by {@link ImageStoreConfiguration}.
 */
public interface ImageStore {

    /** Keeps {@code image} under a new name and returns the URL the browser loads it from. */
    String store(UploadedImage image);
}
