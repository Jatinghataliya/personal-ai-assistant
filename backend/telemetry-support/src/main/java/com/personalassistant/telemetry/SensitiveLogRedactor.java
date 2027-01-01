package com.personalassistant.telemetry;

import java.util.regex.Pattern;

/** Redacts common credential forms and email addresses from structured log string values. */
public final class SensitiveLogRedactor {
    private static final Pattern NAMED_CREDENTIAL = Pattern.compile(
            "(?i)(\\b(?:authorization|access[_-]?token|refresh[_-]?token|client[_-]?secret|password|api[_-]?key)\\b\\s*[:=]\\s*)(?:Bearer\\s+)?([^\\s,;\\\"'}]+)");
    private static final Pattern BEARER = Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=-]+");
    private static final Pattern JWT = Pattern.compile("\\beyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}(?:\\.[A-Za-z0-9_-]{8,})?\\b");
    private static final Pattern EMAIL = Pattern.compile("(?i)\\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}\\b");

    private SensitiveLogRedactor() {
    }

    public static String redact(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        return EMAIL.matcher(JWT.matcher(BEARER.matcher(
                NAMED_CREDENTIAL.matcher(value).replaceAll("$1[REDACTED]")).replaceAll("Bearer [REDACTED]")
                ).replaceAll("[REDACTED_TOKEN]")).replaceAll("[REDACTED_EMAIL]");
    }
}
