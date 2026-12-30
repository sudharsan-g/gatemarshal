package com.gatemarshal.dashboard;

import java.io.IOException;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

/**
 * Serves the built dashboard from the backend's own port (T45): the Docker image puts
 * {@code dashboard/dist} in {@code classpath:/static}. A path that is not a file, such as
 * /rules/payment.max_attempts, gets index.html, so the dashboard's own routes work on reload.
 * API paths are never answered with the page. In development there is no built dashboard, and
 * Vite serves it on :5173 instead.
 */
@Configuration
public class DashboardWebConfig implements WebMvcConfigurer {

    /** A missing file stays a 404; rule keys such as payment.max_attempts are pages, not files. */
    static final java.util.regex.Pattern ASSET =
            java.util.regex.Pattern.compile(".*\\.(js|mjs|css|map|html|json|svg|png|jpe?g|gif|webp|ico|txt|woff2?|ttf)$");

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/**").addResourceLocations("classpath:/static/").resourceChain(true)
                .addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String path, Resource location) throws IOException {
                        Resource file = location.createRelative(path);
                        if (file.exists() && file.isReadable()) {
                            return file;
                        }
                        if (path.startsWith("api/") || path.startsWith("actuator/") || ASSET.matcher(path).matches()) {
                            return null;
                        }
                        Resource page = new ClassPathResource("static/index.html");
                        return page.exists() ? page : null;
                    }
                });
    }
}
