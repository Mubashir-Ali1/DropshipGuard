package org.example.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The app (on another port in development) calls the API from the browser: a controller without @CrossOrigin
 * answers its preflight with 403, and the page says "Cannot reach the server".
 */
class CorsCoverageTest {

    @Test
    void everyControllerAllowsTheApp() throws ClassNotFoundException {
        ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
        scan.addIncludeFilter(new AnnotationTypeFilter(RestController.class));
        List<String> missing = new ArrayList<>();
        for (BeanDefinition d : scan.findCandidateComponents("org.example")) {
            Class<?> c = Class.forName(d.getBeanClassName());
            boolean fixture = c.getProtectionDomain().getCodeSource().getLocation().getPath().contains("test-classes");
            if (!fixture && !c.isAnnotationPresent(CrossOrigin.class)) {
                missing.add(c.getSimpleName());
            }
        }
        assertTrue(missing.isEmpty(), "Add @CrossOrigin(origins = \"*\") to: " + missing);
    }
}
