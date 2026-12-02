package com.example.courtbooking.storage;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Serves files saved by LocalStorageService: GET /uploads/courts/3/abc.png. */
@Configuration
public class LocalStorageWebConfig implements WebMvcConfigurer {

    private final LocalStorageService storage;

    public LocalStorageWebConfig(LocalStorageService storage) {
        this.storage = storage;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String location = storage.root().toUri().toString();
        if (!location.endsWith("/")) {
            location += "/"; // Spring needs a trailing slash to treat the location as a folder
        }
        registry.addResourceHandler(LocalStorageService.URL_PREFIX + "**")
                .addResourceLocations(location);
    }
}
