package com.personalassistant.orchestration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class AiOrchestrationServiceApplicationTests {
    @Autowired
    private Environment environment;

    @Test
    void contextLoads() {
        assertEquals("readinessState,rabbit", environment
                .getProperty("management.endpoint.health.group.readiness.include"));
        assertTrue(environment.getProperty("management.endpoints.web.exposure.include").contains("prometheus"));
        assertEquals("ecs", environment.getProperty("logging.structured.format.console"));
    }
}
