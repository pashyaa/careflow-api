package com.careflow.serviceops.config;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;

/**
 * Pure (Spring-free) rules for the settings a non-local deployment must supply explicitly.
 * Returns every problem at once so an operator can fix them in one pass.
 */
public final class NonLocalSettings {

    static final String DEV_JWT_SECRET = "dev-only-secret-please-override-me-32chars-min";
    static final String DEV_DB_PASSWORD = "careflow";
    static final int MIN_JWT_SECRET_BYTES = 32;
    static final long MIN_JWT_EXPIRATION_MS = 60_000L;          // 1 minute
    static final long MAX_JWT_EXPIRATION_MS = 86_400_000L;      // 24 hours

    private NonLocalSettings() {
    }

    public static List<String> problems(Function<String, String> property, Collection<String> activeProfiles) {
        List<String> problems = new ArrayList<>();

        if (activeProfiles.contains("dev") || activeProfiles.contains("test")) {
            problems.add("Profile 'non-local' must not be combined with 'dev' or 'test' "
                    + "(those profiles load demo fixtures). Active profiles: " + activeProfiles);
        }

        String url = blankToNull(property.apply("spring.datasource.url"));
        if (url == null) {
            problems.add("DB_URL is required (e.g. jdbc:postgresql://db-host:5432/careflow).");
        } else if (!url.startsWith("jdbc:postgresql://")) {
            problems.add("DB_URL must start with 'jdbc:postgresql://'.");
        }

        if (blankToNull(property.apply("spring.datasource.username")) == null) {
            problems.add("DB_USERNAME is required.");
        }

        String dbPassword = blankToNull(property.apply("spring.datasource.password"));
        if (dbPassword == null) {
            problems.add("DB_PASSWORD is required.");
        } else if (DEV_DB_PASSWORD.equals(dbPassword)) {
            problems.add("DB_PASSWORD must not be the local development default.");
        }

        String secret = blankToNull(property.apply("jwt.secret"));
        if (secret == null) {
            problems.add("CAREFLOW_JWT_SECRET is required.");
        } else {
            if (secret.getBytes(StandardCharsets.UTF_8).length < MIN_JWT_SECRET_BYTES) {
                problems.add("CAREFLOW_JWT_SECRET must be at least " + MIN_JWT_SECRET_BYTES + " bytes long.");
            }
            if (secret.equals(DEV_JWT_SECRET) || secret.toLowerCase().startsWith("dev-only")) {
                problems.add("CAREFLOW_JWT_SECRET must not be the local development secret.");
            }
        }

        String expiration = blankToNull(property.apply("jwt.expiration"));
        if (expiration == null) {
            problems.add("CAREFLOW_JWT_EXPIRATION_MS is required (milliseconds).");
        } else {
            try {
                long ms = Long.parseLong(expiration.trim());
                if (ms < MIN_JWT_EXPIRATION_MS || ms > MAX_JWT_EXPIRATION_MS) {
                    problems.add("CAREFLOW_JWT_EXPIRATION_MS must be between " + MIN_JWT_EXPIRATION_MS
                            + " and " + MAX_JWT_EXPIRATION_MS + " (milliseconds).");
                }
            } catch (NumberFormatException e) {
                problems.add("CAREFLOW_JWT_EXPIRATION_MS must be a whole number of milliseconds.");
            }
        }

        String origin = blankToNull(property.apply("careflow.cors.allowed-origin"));
        if (origin == null) {
            problems.add("CORS_ALLOWED_ORIGIN is required (e.g. https://app.example.com).");
        } else if (!isValidOrigin(origin)) {
            problems.add("CORS_ALLOWED_ORIGIN must be a single http(s) origin with no path, "
                    + "wildcard or trailing slash (e.g. https://app.example.com).");
        }

        String port = blankToNull(property.apply("server.port"));
        if (port != null) {
            try {
                int p = Integer.parseInt(port.trim());
                if (p < 1 || p > 65535) {
                    problems.add("SERVER_PORT must be between 1 and 65535.");
                }
            } catch (NumberFormatException e) {
                problems.add("SERVER_PORT must be a number.");
            }
        }
        return problems;
    }

    static boolean isValidOrigin(String origin) {
        if (origin.contains("*") || origin.endsWith("/")) {
            return false;
        }
        try {
            URI uri = URI.create(origin);
            boolean schemeOk = "http".equals(uri.getScheme()) || "https".equals(uri.getScheme());
            boolean noPath = uri.getRawPath() == null || uri.getRawPath().isEmpty();
            return schemeOk && uri.getHost() != null && noPath
                    && uri.getQuery() == null && uri.getFragment() == null && uri.getUserInfo() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}