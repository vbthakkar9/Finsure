package com.finsure.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * Deployment-level settings (environment specific). Business behaviour is NOT configured
 * here; it lives in the database-backed configuration engine.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "finsure")
public class FinsureProperties {

    private final Cors cors = new Cors();
    private final Frontend frontend = new Frontend();
    private final Bootstrap bootstrap = new Bootstrap();

    @Getter
    @Setter
    public static class Cors {
        /** Allowed origins when the SPA is hosted on a different origin. Empty = same-origin only. */
        private List<String> allowedOrigins = new ArrayList<>();
    }

    @Getter
    @Setter
    public static class Frontend {
        /** Public base URL of the web application, used for links in emails. */
        private String baseUrl = "http://localhost:5173";
    }

    @Getter
    @Setter
    public static class Bootstrap {
        /** If set (with password) and no platform administrator exists, one is created at startup. */
        private String platformAdminEmail;
        private String platformAdminPassword;
    }
}
