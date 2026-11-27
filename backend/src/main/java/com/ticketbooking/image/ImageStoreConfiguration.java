package com.ticketbooking.image;

import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Picks the image store once, at startup (ADR 0009): Cloudinary when {@code CLOUDINARY_URL} is
 * set, otherwise the local directory {@code ticket-booking.images.directory}, which the backend
 * then also serves under {@code /images/}.
 */
@Configuration(proxyBeanMethods = false)
class ImageStoreConfiguration {

    private static final Logger LOG = LoggerFactory.getLogger(ImageStoreConfiguration.class);

    @Bean
    ImageStore imageStore(@Value("${CLOUDINARY_URL:}") String cloudinaryUrl,
                          @Value("${ticket-booking.images.directory}") Path directory) {
        if (!cloudinaryUrl.isBlank()) {
            LOG.info("Event images are uploaded to Cloudinary");
            return new CloudinaryImageStore(cloudinaryUrl);
        }
        LocalImageStore local = new LocalImageStore(directory);
        LOG.info("Event images are stored in {}", local.directory());
        return local;
    }

    @Bean
    WebMvcConfigurer localImages(ImageStore store) {
        return new WebMvcConfigurer() {
            @Override
            public void addResourceHandlers(ResourceHandlerRegistry registry) {
                if (store instanceof LocalImageStore local) {
                    registry.addResourceHandler(LocalImageStore.URL_PATH + "**")
                            .addResourceLocations(local.directory().toUri().toString());
                }
            }
        };
    }
}
