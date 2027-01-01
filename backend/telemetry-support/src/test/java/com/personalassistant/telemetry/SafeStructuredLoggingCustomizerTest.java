package com.personalassistant.telemetry;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.boot.json.JsonWriter;

class SafeStructuredLoggingCustomizerTest {
    @Test
    void structuredLogJsonRedactsCredentialsAndEmailAddresses() {
        JsonWriter<Object> writer = JsonWriter.of(members -> {
            members.add("message", Object::toString);
            new SafeStructuredLoggingCustomizer().customize(members);
        });

        String json = writer.writeToString("authorization=Bearer abc.def.ghi contact jane.doe@example.test");

        assertTrue(json.contains("[REDACTED]"));
        assertTrue(json.contains("[REDACTED_EMAIL]"));
        assertFalse(json.contains("abc.def.ghi"));
        assertFalse(json.contains("jane.doe@example.test"));
    }

    @Test
    void structuredLogJsonRedactsSensitiveFieldsByName() {
        JsonWriter<Object> writer = JsonWriter.of(members -> {
            members.add("password", Object::toString);
            new SafeStructuredLoggingCustomizer().customize(members);
        });

        String json = writer.writeToString("never-log-this");

        assertTrue(json.contains("[REDACTED]"));
        assertFalse(json.contains("never-log-this"));
    }

    @Test
    void structuredLogJsonRedactsJwtAndPasswordAssignments() {
        String jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjMifQ.signaturevalue";
        String json = SensitiveLogRedactor.redact("password=super-secret token=" + jwt);

        assertTrue(json.contains("password=[REDACTED]"));
        assertTrue(json.contains("[REDACTED_TOKEN]"));
        assertFalse(json.contains("super-secret"));
        assertFalse(json.contains(jwt));
    }
}
