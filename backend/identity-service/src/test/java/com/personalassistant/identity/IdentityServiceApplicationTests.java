package com.personalassistant.identity;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;
import java.util.Set;
import java.time.Duration;
import javax.sql.DataSource;
import org.postgresql.Driver;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import com.personalassistant.identity.domain.AccountStatus;
import com.personalassistant.identity.persistence.IdentityRepository;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers(disabledWithoutDocker = true)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class IdentityServiceApplicationTests {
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
            statement.execute("CREATE TABLE communication.permission_probe (id INTEGER PRIMARY KEY)");
        }
    }

    @Test
    @Order(1)
    void cleanStartupMigratesOnlyTheIdentitySchema() {
        try (ConfigurableApplicationContext context = startApplication()) {
            assertNotNull(context);
            assertEquals("readinessState,db", context.getEnvironment()
                    .getProperty("management.endpoint.health.group.readiness.include"));
            assertTrue(context.getEnvironment().getProperty("management.endpoints.web.exposure.include")
                    .contains("prometheus"));
            assertEquals("ecs", context.getEnvironment().getProperty("logging.structured.format.console"));
        }
        try (Connection connection = migrationConnection(); Statement statement = connection.createStatement()) {
            assertEquals(2, scalar(statement, "SELECT count(*) FROM identity.identity_flyway_schema_history WHERE success"));
        } catch (SQLException exception) {
            throw new AssertionError(exception);
        }
        try (Connection connection = runtimeConnection(); Statement statement = connection.createStatement()) {
            assertEquals(3, scalar(statement, "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'identity' AND table_name IN ('user_profile', 'app_role', 'user_role_assignment')"));
            assertEquals(2, scalar(statement, "SELECT count(*) FROM identity.app_role WHERE role_code IN ('OWNER', 'ADMIN')"));
            assertEquals(1, scalar(statement, "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'identity' AND table_name = 'keycloak_projection_outbox'"));
            assertEquals(0, scalar(statement, "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'communication' AND table_name <> 'permission_probe'"));
        } catch (SQLException exception) {
            throw new AssertionError(exception);
        }
    }

    @Test
    @Order(2)
    void migrationConstraintsAndIndexesExist() throws SQLException {
        try (Connection connection = runtimeConnection(); Statement statement = connection.createStatement()) {
            assertEquals(1, scalar(statement, "SELECT count(*) FROM pg_namespace n JOIN pg_roles r ON r.oid = n.nspowner WHERE n.nspname = 'identity' AND r.rolname = 'identity_migrator'"));
            assertTrue(scalar(statement, "SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid JOIN pg_namespace n ON n.oid = t.relnamespace WHERE n.nspname = 'identity' AND t.relname = 'user_role_assignment'") >= 4);
            assertTrue(scalar(statement, "SELECT count(*) FROM pg_indexes WHERE schemaname = 'identity' AND indexname IN ('uq_user_profile_keycloak_identity', 'uq_user_role_assignment_active', 'ix_user_role_assignment_user_id', 'ix_user_role_assignment_role_code')") >= 4);
        }
    }

    @Test
    @Order(3)
    void runtimeCanPerformDmlButCannotUseDdlOrOtherSchemas() throws SQLException {
        UUID userId = UUID.randomUUID();
        try (Connection connection = runtimeConnection()) {
            try (Statement statement = connection.createStatement()) {
                assertEquals(0, scalar(statement, "SELECT count(*) FROM pg_roles WHERE rolname IN ('identity_migrator', 'identity_runtime') AND (rolsuper OR rolcreatedb OR rolcreaterole)"));
            }
            try (var insert = connection.prepareStatement("INSERT INTO identity.user_profile (user_id, keycloak_issuer, keycloak_subject, status) VALUES (?, 'https://issuer.test', ?, 'ACTIVE')")) {
                insert.setObject(1, userId);
                insert.setString(2, "subject-" + UUID.randomUUID());
                assertEquals(1, insert.executeUpdate());
            }
            try (var update = connection.prepareStatement("UPDATE identity.user_profile SET display_name = 'Test User' WHERE user_id = ?")) {
                update.setObject(1, userId);
                assertEquals(1, update.executeUpdate());
            }
            try (var delete = connection.prepareStatement("DELETE FROM identity.user_profile WHERE user_id = ?")) {
                delete.setObject(1, userId);
                assertEquals(1, delete.executeUpdate());
            }
            assertPermissionDenied(() -> connection.createStatement().execute("CREATE TABLE identity.runtime_forbidden (id INTEGER)"));
            assertPermissionDenied(() -> connection.createStatement().execute("SELECT * FROM communication.permission_probe"));
            assertPermissionDenied(() -> connection.createStatement().execute("INSERT INTO communication.permission_probe (id) VALUES (1)"));
            assertPermissionDenied(() -> connection.createStatement().execute("SELECT * FROM identity.identity_flyway_schema_history"));
        }
        assertCannotConnectToKeycloak("identity_runtime", IDENTITY_RUNTIME_PASSWORD);
        assertCannotConnectToKeycloak("identity_migrator", IDENTITY_MIGRATOR_PASSWORD);
        try (Connection migrationConnection = migrationConnection()) {
            assertPermissionDenied(() -> migrationConnection.createStatement().execute("CREATE TABLE communication.migrator_forbidden (id INTEGER)"));
        }
    }

    @Test
    @Order(4)
    void failedMigrationFailsStartupAndDoesNotRecordSuccess() throws SQLException {
        assertThrows(RuntimeException.class, () -> startApplication("--spring.flyway.locations=classpath:db/migration,classpath:db/failing-migration"));
        try (Connection connection = migrationConnection(); Statement statement = connection.createStatement()) {
            assertEquals(0, scalar(statement, "SELECT count(*) FROM identity.identity_flyway_schema_history WHERE version = '99'"));
        }
    }

    @Test
    @Order(5)
    void unavailableDatabaseFailsIdentityStartup() {
        String unavailable = "jdbc:postgresql://127.0.0.1:1/unavailable?currentSchema=identity&connectTimeout=1";
        String[] args = {
                "--spring.main.banner-mode=off",
                "--spring.main.web-application-type=none",
                "--spring.datasource.url=" + unavailable,
                "--spring.datasource.username=identity_runtime",
                "--spring.datasource.password=" + IDENTITY_RUNTIME_PASSWORD,
                "--spring.datasource.hikari.connection-timeout=1000",
                "--spring.flyway.url=" + unavailable,
                "--spring.flyway.user=identity_migrator",
                "--spring.flyway.password=" + IDENTITY_MIGRATOR_PASSWORD,
                "--spring.flyway.connect-retries=0",
                "--spring.security.oauth2.client.registration.keycloak-admin.client-secret=test-only-admin-secret"
        };
        assertThrows(RuntimeException.class, () -> new SpringApplicationBuilder(IdentityServiceApplication.class)
                .web(WebApplicationType.NONE).run(args));
    }

    @Test
    @Order(6)
    void flywayUpgradesAnExistingPriorVersion() throws Exception {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA identity_upgrade_test AUTHORIZATION identity_migrator");
        }
        var base = org.flywaydb.core.Flyway.configure()
                .dataSource(databaseUrl("personal_assistant"), "identity_migrator", IDENTITY_MIGRATOR_PASSWORD)
                .schemas("identity_upgrade_test")
                .defaultSchema("identity_upgrade_test")
                .table("identity_upgrade_history")
                .createSchemas(false);
        base.locations("classpath:db/upgrade/previous").load().migrate();
        base.locations("classpath:db/upgrade/previous", "classpath:db/upgrade/current").load().migrate();
        try (Connection connection = migrationConnection(); Statement statement = connection.createStatement()) {
            assertEquals(2, scalar(statement, "SELECT count(*) FROM identity_upgrade_test.identity_upgrade_history WHERE success"));
            assertEquals(1, scalar(statement, "SELECT count(*) FROM information_schema.columns WHERE table_schema = 'identity_upgrade_test' AND table_name = 'upgrade_probe' AND column_name = 'details'"));
        }
    }

    @Test
    @Order(7)
    void repeatStartupValidatesButDoesNotReapplySuccessfulMigration() throws SQLException {
        try (ConfigurableApplicationContext ignored = startApplication(); ConfigurableApplicationContext ignoredAgain = startApplication()) {
            assertNotNull(ignored);
            assertNotNull(ignoredAgain);
        }
        try (Connection connection = migrationConnection(); Statement statement = connection.createStatement()) {
            assertEquals(2, scalar(statement, "SELECT count(*) FROM identity.identity_flyway_schema_history WHERE success"));
        }
    }

    @Test
    @Order(8)
    void identityLifecycleRepositoryUsesDurableProjectionAndAuditTables() throws Exception {
        IdentityRepository repository = new IdentityRepository(JdbcClient.create(runtimeDataSource()));
        repository.acquireBootstrapLock();
        UUID subjectId = UUID.randomUUID();
        var profile = repository.provision("https://issuer.test", subjectId.toString(), "owner@example.test", "Local Owner");
        assertEquals(AccountStatus.ACTIVE, profile.status());

        assertEquals(1, repository.grantRole(profile.userId(), "OWNER", null));
        repository.enqueueProjection(profile.userId(), "GRANT_ROLE", "OWNER");
        repository.audit(profile.userId(), null, "BOOTSTRAP_OPERATOR", "OWNER_BOOTSTRAPPED",
                "OWNER", "TEST-APPROVAL", null, null);

        assertTrue(repository.hasActiveOwner());
        assertEquals(Set.of("OWNER"), repository.activeRoles(profile.userId()));
        assertEquals(profile.userId(), repository.findByIdentity("https://issuer.test", subjectId.toString()).orElseThrow().userId());
        assertEquals(1, repository.projectionSummary().pendingCount());
        assertEquals(1, repository.profilesForReconciliation(null, 10).size());

        UUID lockToken = UUID.randomUUID();
        var work = repository.claimProjectionWork(10, lockToken, Duration.ofMinutes(2));
        assertEquals(1, work.size());
        assertEquals("GRANT_ROLE", work.getFirst().operation());
        repository.completeProjection(work.getFirst().outboxId(), lockToken);
        assertEquals(0, repository.projectionSummary().pendingCount());

        repository.updateStatus(profile.userId(), AccountStatus.DISABLED);
        assertEquals(0, repository.activeOwnerCount());
    }

    private static ConfigurableApplicationContext startApplication(String... additionalArgs) {
        String[] defaults = {
                "--spring.main.banner-mode=off",
                "--spring.main.web-application-type=none",
                "--spring.datasource.url=" + appUrl(),
                "--spring.datasource.username=identity_runtime",
                "--spring.datasource.password=" + IDENTITY_RUNTIME_PASSWORD,
                "--spring.flyway.url=" + appUrl(),
                "--spring.flyway.user=identity_migrator",
                "--spring.flyway.password=" + IDENTITY_MIGRATOR_PASSWORD,
                "--spring.security.oauth2.client.registration.keycloak-admin.client-secret=test-only-admin-secret"
        };
        String[] args = java.util.stream.Stream.concat(java.util.Arrays.stream(defaults), java.util.Arrays.stream(additionalArgs)).toArray(String[]::new);
        return new SpringApplicationBuilder(IdentityServiceApplication.class).web(WebApplicationType.NONE).run(args);
    }

    private static String appUrl() {
        return APP_URL + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/personal_assistant?currentSchema=identity";
    }

    private static Connection adminConnection() throws SQLException {
        return DriverManager.getConnection(databaseUrl("personal_assistant"), "assistant_bootstrap", BOOTSTRAP_PASSWORD);
    }

    private static Connection migrationConnection() throws SQLException {
        return DriverManager.getConnection(appUrl(), "identity_migrator", IDENTITY_MIGRATOR_PASSWORD);
    }

    private static Connection runtimeConnection() throws SQLException {
        return DriverManager.getConnection(appUrl(), "identity_runtime", IDENTITY_RUNTIME_PASSWORD);
    }

    private static DataSource runtimeDataSource() {
        return new SimpleDriverDataSource(new Driver(), appUrl(), "identity_runtime", IDENTITY_RUNTIME_PASSWORD);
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
