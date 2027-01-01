package com.personalassistant.communication;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class CommunicationServiceApplicationTests {
    private static final String BOOTSTRAP_PASSWORD = secret();
    private static final String APP_OWNER_PASSWORD = secret();
    private static final String KEYCLOAK_PASSWORD = secret();
    private static final String IDENTITY_MIGRATOR_PASSWORD = secret();
    private static final String IDENTITY_RUNTIME_PASSWORD = secret();
    private static final String COMMUNICATION_MIGRATOR_PASSWORD = secret();
    private static final String COMMUNICATION_RUNTIME_PASSWORD = secret();

    @Container
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.7-pg17-bookworm").asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("postgres")
            .withUsername("assistant_bootstrap")
            .withPassword(BOOTSTRAP_PASSWORD)
            .withEnv("APP_DB_NAME", "personal_assistant")
            .withEnv("APP_DB_OWNER", "assistant_migrator")
            .withEnv("APP_DB_OWNER_PASSWORD", APP_OWNER_PASSWORD)
            .withEnv("KEYCLOAK_DB_NAME", "keycloak")
            .withEnv("KEYCLOAK_DB_USER", "keycloak")
            .withEnv("KEYCLOAK_DB_PASSWORD", KEYCLOAK_PASSWORD)
            .withEnv("IDENTITY_DB_MIGRATOR_USER", "identity_migrator")
            .withEnv("IDENTITY_DB_MIGRATOR_PASSWORD", IDENTITY_MIGRATOR_PASSWORD)
            .withEnv("IDENTITY_DB_RUNTIME_USER", "identity_runtime")
            .withEnv("IDENTITY_DB_RUNTIME_PASSWORD", IDENTITY_RUNTIME_PASSWORD)
            .withEnv("COMMUNICATION_DB_MIGRATOR_USER", "communication_migrator")
            .withEnv("COMMUNICATION_DB_MIGRATOR_PASSWORD", COMMUNICATION_MIGRATOR_PASSWORD)
            .withEnv("COMMUNICATION_DB_RUNTIME_USER", "communication_runtime")
            .withEnv("COMMUNICATION_DB_RUNTIME_PASSWORD", COMMUNICATION_RUNTIME_PASSWORD);

    private static final String APP_URL = "jdbc:postgresql://";

    @BeforeAll
    static void provisionRolesAndSchemasUsingM1Scripts() throws Exception {
        Path root = repositoryRoot();
        POSTGRES.copyFileToContainer(MountableFile.forHostPath(root.resolve("infrastructure/docker/postgres/init/01-create-databases.sh")),
                "/tmp/01-create-databases.sh");
        POSTGRES.copyFileToContainer(MountableFile.forHostPath(root.resolve("infrastructure/docker/postgres/init/02-configure-application-roles.sh")),
                "/tmp/02-configure-application-roles.sh");
        assertScriptSucceeded(POSTGRES.execInContainer("bash", "/tmp/01-create-databases.sh"));
        assertScriptSucceeded(POSTGRES.execInContainer("bash", "/tmp/02-configure-application-roles.sh"));
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE identity.permission_probe (id INTEGER PRIMARY KEY)");
        }
    }

    @Test
    @Order(1)
    void cleanStartupMigratesOnlyTheCommunicationSchema() {
        try (ConfigurableApplicationContext context = startApplication()) {
            assertNotNull(context);
            assertEquals("readinessState,db,rabbit", context.getEnvironment()
                    .getProperty("management.endpoint.health.group.readiness.include"));
            assertTrue(context.getEnvironment().getProperty("management.endpoints.web.exposure.include")
                    .contains("prometheus"));
            assertEquals("ecs", context.getEnvironment().getProperty("logging.structured.format.console"));
        }
        try (Connection connection = migrationConnection(); Statement statement = connection.createStatement()) {
            assertEquals(2, scalar(statement, "SELECT count(*) FROM communication.communication_flyway_schema_history WHERE success"));
        } catch (SQLException exception) {
            throw new AssertionError(exception);
        }
        try (Connection connection = runtimeConnection(); Statement statement = connection.createStatement()) {
            assertEquals(2, scalar(statement, "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'communication' AND table_name IN ('conversation', 'message')"));
            assertEquals(0, scalar(statement, "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'identity' AND table_name <> 'permission_probe'"));
        } catch (SQLException exception) {
            throw new AssertionError(exception);
        }
    }

    @Test
    @Order(2)
    void migrationConstraintsAndIndexesExist() throws SQLException {
        try (Connection connection = runtimeConnection(); Statement statement = connection.createStatement()) {
            assertEquals(1, scalar(statement, "SELECT count(*) FROM pg_namespace n JOIN pg_roles r ON r.oid = n.nspowner WHERE n.nspname = 'communication' AND r.rolname = 'communication_migrator'"));
            assertTrue(scalar(statement, "SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace WHERE n.nspname = 'communication' AND t.relname = 'message'") >= 4);
            assertTrue(scalar(statement, "SELECT count(*) FROM pg_indexes WHERE schemaname = 'communication' AND indexname IN ('uq_message_conversation_sequence', 'ix_message_user_conversation_sequence', 'ix_message_conversation_owner', 'ix_conversation_user_updated')") >= 4);
        }
    }

    @Test
    @Order(3)
    void runtimeCanUseOnlyCommunicationDmlAndOwnershipIsEnforced() throws SQLException {
        UUID conversationId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        try (Connection connection = runtimeConnection()) {
            try (Statement statement = connection.createStatement()) {
                assertEquals(0, scalar(statement, "SELECT count(*) FROM pg_roles WHERE rolname IN ('communication_migrator', 'communication_runtime') AND (rolsuper OR rolcreatedb OR rolcreaterole)"));
            }
            try (var insert = connection.prepareStatement("INSERT INTO communication.conversation (conversation_id, user_id, title) VALUES (?, ?, 'Integration test')")) {
                insert.setObject(1, conversationId);
                insert.setObject(2, ownerId);
                assertEquals(1, insert.executeUpdate());
            }
            try (var insert = connection.prepareStatement("INSERT INTO communication.message (conversation_id, user_id, sequence_number, role, content) VALUES (?, ?, 1, 'USER', 'hello')")) {
                insert.setObject(1, conversationId);
                insert.setObject(2, ownerId);
                assertEquals(1, insert.executeUpdate());
            }
            try (var update = connection.prepareStatement("UPDATE communication.message SET content = 'updated' WHERE conversation_id = ? AND sequence_number = 1")) {
                update.setObject(1, conversationId);
                assertEquals(1, update.executeUpdate());
            }
            try (var delete = connection.prepareStatement("DELETE FROM communication.conversation WHERE conversation_id = ?")) {
                delete.setObject(1, conversationId);
                assertEquals(1, delete.executeUpdate());
            }
            assertPermissionDenied(() -> connection.createStatement().execute("CREATE TABLE communication.runtime_forbidden (id INTEGER)"));
            assertPermissionDenied(() -> connection.createStatement().execute("SELECT * FROM identity.permission_probe"));
            assertPermissionDenied(() -> connection.createStatement().execute("INSERT INTO identity.permission_probe (id) VALUES (1)"));
            assertPermissionDenied(() -> connection.createStatement().execute("SELECT * FROM communication.communication_flyway_schema_history"));
        }
        assertCannotConnectToKeycloak("communication_runtime", COMMUNICATION_RUNTIME_PASSWORD);
        assertCannotConnectToKeycloak("communication_migrator", COMMUNICATION_MIGRATOR_PASSWORD);
        try (Connection migrationConnection = migrationConnection()) {
            assertPermissionDenied(() -> migrationConnection.createStatement().execute("CREATE TABLE identity.migrator_forbidden (id INTEGER)"));
        }
    }

    @Test
    @Order(4)
    void messageConstraintsRejectWrongOwnerAndDuplicateSequence() throws SQLException {
        UUID conversationId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        try (Connection connection = runtimeConnection()) {
            try (var insert = connection.prepareStatement("INSERT INTO communication.conversation (conversation_id, user_id) VALUES (?, ?)")) {
                insert.setObject(1, conversationId);
                insert.setObject(2, ownerId);
                insert.executeUpdate();
            }
            try (var insert = connection.prepareStatement("INSERT INTO communication.message (conversation_id, user_id, sequence_number, role, content) VALUES (?, ?, 1, 'USER', 'first')")) {
                insert.setObject(1, conversationId);
                insert.setObject(2, ownerId);
                insert.executeUpdate();
            }
            SQLException wrongOwner = assertThrows(SQLException.class, () -> {
                try (var insert = connection.prepareStatement("INSERT INTO communication.message (conversation_id, user_id, sequence_number, role, content) VALUES (?, ?, 2, 'USER', 'wrong owner')")) {
                    insert.setObject(1, conversationId);
                    insert.setObject(2, UUID.randomUUID());
                    insert.executeUpdate();
                }
            });
            assertEquals("23503", wrongOwner.getSQLState());
            SQLException duplicateSequence = assertThrows(SQLException.class, () -> {
                try (var insert = connection.prepareStatement("INSERT INTO communication.message (conversation_id, user_id, sequence_number, role, content) VALUES (?, ?, 1, 'ASSISTANT', 'duplicate')")) {
                    insert.setObject(1, conversationId);
                    insert.setObject(2, ownerId);
                    insert.executeUpdate();
                }
            });
            assertEquals("23505", duplicateSequence.getSQLState());
        }
    }

    @Test
    @Order(5)
    void failedMigrationFailsStartupAndDoesNotRecordSuccess() throws SQLException {
        assertThrows(RuntimeException.class, () -> startApplication("--spring.flyway.locations=classpath:db/migration,classpath:db/failing-migration"));
        try (Connection connection = migrationConnection(); Statement statement = connection.createStatement()) {
            assertEquals(0, scalar(statement, "SELECT count(*) FROM communication.communication_flyway_schema_history WHERE version = '99'"));
        }
    }

    @Test
    @Order(6)
    void unavailableDatabaseFailsCommunicationStartup() {
        String unavailable = "jdbc:postgresql://127.0.0.1:1/unavailable?currentSchema=communication&connectTimeout=1";
        String[] args = {
                "--spring.main.banner-mode=off",
                "--spring.main.web-application-type=none",
                "--spring.datasource.url=" + unavailable,
                "--spring.datasource.username=communication_runtime",
                "--spring.datasource.password=" + COMMUNICATION_RUNTIME_PASSWORD,
                "--spring.datasource.hikari.connection-timeout=1000",
                "--spring.flyway.url=" + unavailable,
                "--spring.flyway.user=communication_migrator",
                "--spring.flyway.password=" + COMMUNICATION_MIGRATOR_PASSWORD,
                "--spring.flyway.connect-retries=0"
        };
        assertThrows(RuntimeException.class, () -> new SpringApplicationBuilder(CommunicationServiceApplication.class)
                .web(WebApplicationType.NONE).run(args));
    }

    @Test
    @Order(7)
    void flywayUpgradesAnExistingPriorVersion() throws Exception {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA communication_upgrade_test AUTHORIZATION communication_migrator");
        }
        var base = org.flywaydb.core.Flyway.configure()
                .dataSource(databaseUrl("personal_assistant"), "communication_migrator", COMMUNICATION_MIGRATOR_PASSWORD)
                .schemas("communication_upgrade_test")
                .defaultSchema("communication_upgrade_test")
                .table("communication_upgrade_history")
                .createSchemas(false);
        base.locations("classpath:db/upgrade/previous").load().migrate();
        base.locations("classpath:db/upgrade/previous", "classpath:db/upgrade/current").load().migrate();
        try (Connection connection = migrationConnection(); Statement statement = connection.createStatement()) {
            assertEquals(2, scalar(statement, "SELECT count(*) FROM communication_upgrade_test.communication_upgrade_history WHERE success"));
            assertEquals(1, scalar(statement, "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'communication_upgrade_test' AND table_name = 'upgrade_probe' AND column_name = 'details'"));
        }
    }

    @Test
    @Order(8)
    void repeatStartupValidatesButDoesNotReapplySuccessfulMigration() throws SQLException {
        try (ConfigurableApplicationContext first = startApplication(); ConfigurableApplicationContext second = startApplication()) {
            assertNotNull(first);
            assertNotNull(second);
        }
        try (Connection connection = migrationConnection(); Statement statement = connection.createStatement()) {
            assertEquals(2, scalar(statement, "SELECT count(*) FROM communication.communication_flyway_schema_history WHERE success"));
        }
    }

    private static ConfigurableApplicationContext startApplication(String... additionalArgs) {
        String[] defaults = {
                "--spring.main.banner-mode=off",
                "--spring.main.web-application-type=none",
                "--spring.datasource.url=" + appUrl(),
                "--spring.datasource.username=communication_runtime",
                "--spring.datasource.password=" + COMMUNICATION_RUNTIME_PASSWORD,
                "--spring.flyway.url=" + appUrl(),
                "--spring.flyway.user=communication_migrator",
                "--spring.flyway.password=" + COMMUNICATION_MIGRATOR_PASSWORD
        };
        String[] args = java.util.stream.Stream.concat(java.util.Arrays.stream(defaults), java.util.Arrays.stream(additionalArgs)).toArray(String[]::new);
        return new SpringApplicationBuilder(CommunicationServiceApplication.class).web(WebApplicationType.NONE).run(args);
    }

    private static String appUrl() {
        return APP_URL + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/personal_assistant?currentSchema=communication";
    }

    private static Connection adminConnection() throws SQLException {
        return DriverManager.getConnection(databaseUrl("personal_assistant"), "assistant_bootstrap", BOOTSTRAP_PASSWORD);
    }

    private static Connection migrationConnection() throws SQLException {
        return DriverManager.getConnection(appUrl(), "communication_migrator", COMMUNICATION_MIGRATOR_PASSWORD);
    }

    private static Connection runtimeConnection() throws SQLException {
        return DriverManager.getConnection(appUrl(), "communication_runtime", COMMUNICATION_RUNTIME_PASSWORD);
    }

    private static String databaseUrl(String database) {
        return APP_URL + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    private static void assertCannotConnectToKeycloak(String user, String password) {
        SQLException error = assertThrows(SQLException.class,
                () -> DriverManager.getConnection(databaseUrl("keycloak"), user, password));
        assertEquals("42501", error.getSQLState());
    }

    private static void assertPermissionDenied(SqlAction action) {
        SQLException error = assertThrows(SQLException.class, action::run);
        assertEquals("42501", error.getSQLState());
    }

    private static int scalar(Statement statement, String sql) throws SQLException {
        try (ResultSet result = statement.executeQuery(sql)) {
            assertTrue(result.next());
            return result.getInt(1);
        }
    }

    private static void assertScriptSucceeded(ExecResult result) {
        assertEquals(0, result.getExitCode(), result.getStdout() + result.getStderr());
    }

    private static Path repositoryRoot() {
        Path path = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (path != null && !Files.exists(path.resolve("infrastructure/docker/postgres/init/01-create-databases.sh"))) {
            path = path.getParent();
        }
        if (path == null) {
            throw new IllegalStateException("Could not find the repository root for PostgreSQL init scripts");
        }
        return path;
    }

    private static String secret() {
        return "test-" + UUID.randomUUID();
    }

    @FunctionalInterface
    private interface SqlAction {
        void run() throws SQLException;
    }
}
