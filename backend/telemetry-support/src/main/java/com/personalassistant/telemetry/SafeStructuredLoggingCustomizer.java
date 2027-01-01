package com.personalassistant.telemetry;

import java.util.Locale;
import org.springframework.boot.json.JsonWriter;
import org.springframework.boot.logging.structured.StructuredLoggingJsonMembersCustomizer;

/** Applies conservative credential and email redaction to string fields in structured logs. */
public final class SafeStructuredLoggingCustomizer implements StructuredLoggingJsonMembersCustomizer<Object> {

    @Override
    public void customize(JsonWriter.Members<Object> members) {
        members.applyingValueProcessor(new JsonWriter.ValueProcessor<Object>() {
            @Override
            public Object processValue(JsonWriter.MemberPath path, Object value) {
                if (!(value instanceof String string)) {
                    return value;
                }
                if (isSensitiveField(path.toUnescapedString())) {
                    return "[REDACTED]";
                }
                return SensitiveLogRedactor.redact(string);
            }
        });
    }

    private static boolean isSensitiveField(String path) {
        String normalized = path.toLowerCase(Locale.ROOT);
        return isField(normalized, "authorization") || isField(normalized, "cookie")
                || isField(normalized, "set-cookie") || isField(normalized, "access_token")
                || isField(normalized, "refresh_token") || isField(normalized, "client_secret")
                || isField(normalized, "password") || isField(normalized, "api_key");
    }

    private static boolean isField(String path, String name) {
        return path.equals(name) || path.endsWith("." + name);
    }
}
