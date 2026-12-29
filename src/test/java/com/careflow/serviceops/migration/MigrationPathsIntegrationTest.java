package com.careflow.serviceops.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Drives Flyway directly against throw-away databases: empty non-local, empty dev, upgrade, parity. */
@Tag("integration")
class MigrationPathsIntegrationTest {

    private static final String LEGACY = "classpath:db/migration";
    private static final String BASELINE = "classpath:db/baseline";
    private static final String SCHEMA = "classpath:db/schema";
    private static final String FIXTURES = "classpath:db/fixtures";
    private static final String[] DEV_PATH = {LEGACY, SCHEMA, FIXTURES};
    private static final String[] NON_LOCAL_PATH = {BASELINE, SCHEMA};

    private static final List<String> DEMO_TABLES = List.of(
            "organizations", "users", "user_roles", "service_sites", "assets", "technicians",
            "sla_policies", "sla_holidays", "work_orders", "work_order_status_history");

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine")
            .withDatabaseName("careflow_admin")
            .withUsername("careflow_test")
            .withPassword("careflow_test_" + Long.toHexString(System.nanoTime()));

    private static final AtomicInteger COUNTER = new AtomicInteger();

    @BeforeAll
    static void start() {
        POSTGRES.start();
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    // ---- helpers ---------------------------------------------------------------------------

    private static String freshDatabase() {
        String name = "mig_" + COUNTER.incrementAndGet();
        try (Connection c = DriverManager.getConnection(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            s.execute("CREATE DATABASE " + name);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
        return name;
    }

    private static String url(String db) {
        return POSTGRES.getJdbcUrl().replace("/" + POSTGRES.getDatabaseName(), "/" + db);
    }

    private static Flyway flyway(String db, String... locations) {
        return Flyway.configure()
                .dataSource(url(db), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations(locations)
                .validateOnMigrate(true)
                .cleanDisabled(true)
                .load();
    }

    private static JdbcTemplate jdbc(String db) {
        return new JdbcTemplate(new DriverManagerDataSource(url(db), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    private static long count(JdbcTemplate jdbc, String table) {
        Long n = jdbc.queryForObject("select count(*) from " + table, Long.class);
        return n == null ? 0 : n;
    }

    private static Map<String, Integer> appliedLegacyChecksums(JdbcTemplate jdbc) {
        Map<String, Integer> result = new TreeMap<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "select version, checksum from flyway_schema_history "
                        + "where success and version is not null and version::int <= 9")) {
            result.put((String) row.get("version"), ((Number) row.get("checksum")).intValue());
        }
        return result;
    }

    private static List<String> structure(JdbcTemplate jdbc) {
        List<String> out = new ArrayList<>();
        out.addAll(jdbc.queryForList("""
                select 'column|' || table_name || '|' || column_name || '|' || data_type || '|'
                       || coalesce(character_maximum_length::text, '-') || '|' || is_nullable || '|'
                       || coalesce(column_default, '-')
                from information_schema.columns
                where table_schema = 'public' and table_name <> 'flyway_schema_history'
                order by 1""", String.class));
        out.addAll(jdbc.queryForList("""
                select 'constraint|' || conrelid::regclass::text || '|' || conname || '|'
                       || pg_get_constraintdef(oid)
                from pg_constraint
                where connamespace = 'public'::regnamespace and contype <> 'n'
                  and conrelid::regclass::text <> 'flyway_schema_history'
                order by 1""", String.class));
        out.addAll(jdbc.queryForList("""
                select 'index|' || tablename || '|' || indexname || '|' || indexdef
                from pg_indexes
                where schemaname = 'public' and tablename <> 'flyway_schema_history'
                order by 1""", String.class));
        return out;
    }

    // ---- tests -----------------------------------------------------------------------------

    @Test
    void emptyNonLocalPathCreatesSchemaAndReferenceDataButNoDemoRecords() {
        String db = freshDatabase();
        flyway(db, NON_LOCAL_PATH).migrate();
        JdbcTemplate jdbc = jdbc(db);

        for (String table : DEMO_TABLES) {
            assertThat(count(jdbc, table)).as(table + " must be empty on a clean non-local database").isZero();
        }
        assertThat(jdbc.queryForList("select name from roles", String.class))
                .containsExactlyInAnyOrder("ROLE_ADMIN", "ROLE_PLANNER", "ROLE_TECHNICIAN", "ROLE_CUSTOMER_VIEWER");
        assertThat(jdbc.queryForList("select category || ':' || code from reason_codes", String.class))
                .contains("RESOLUTION:FIXED", "RESOLUTION:NO_FAULT_FOUND", "CANCELLATION:DUPLICATE",
                        "CANCELLATION:OUT_OF_SCOPE");
        assertThat(count(jdbc, "reason_codes")).isGreaterThanOrEqualTo(10);

        List<String> versions = jdbc.queryForList(
                "select version from flyway_schema_history where version is not null order by installed_rank",
                String.class);
        assertThat(versions.get(0)).isEqualTo("9");
        assertThat(versions).doesNotContain("2", "4", "7");
    }

    @Test
    void emptyDevPathStillProvisionsFixtures() {
        String db = freshDatabase();
        flyway(db, DEV_PATH).migrate();
        JdbcTemplate jdbc = jdbc(db);

        assertThat(count(jdbc, "organizations")).isGreaterThanOrEqualTo(2);
        assertThat(count(jdbc, "users")).isGreaterThanOrEqualTo(6);
        assertThat(count(jdbc, "work_orders")).isGreaterThanOrEqualTo(7);
        assertThat(jdbc.queryForList("select version from flyway_schema_history where version is not null "
                + "order by installed_rank", String.class)).startsWith("1", "2", "3", "4", "5", "6", "7", "8", "9");
    }

    @Test
    void existingDevDatabaseUpgradesWithoutTouchingAppliedMigrations() {
        String db = freshDatabase();
        flyway(db, LEGACY).migrate();               // a dev DB exactly as it exists before CFP-01
        JdbcTemplate jdbc = jdbc(db);
        assertThat(appliedLegacyChecksums(jdbc)).isEqualTo(LegacyMigrationChecksums.EXPECTED);
        long usersBefore = count(jdbc, "users");

        Flyway upgraded = flyway(db, DEV_PATH);     // the new dev configuration
        upgraded.migrate();                          // validateOnMigrate checks applied V1-V9, then applies V10+
        upgraded.validate();                         // nothing may be pending or mismatched afterwards

        assertThat(appliedLegacyChecksums(jdbc)).isEqualTo(LegacyMigrationChecksums.EXPECTED);
        assertThat(count(jdbc, "users")).isEqualTo(usersBefore).isGreaterThanOrEqualTo(6);
        assertThat(count(jdbc, "work_orders")).isGreaterThanOrEqualTo(7);
        assertThat(count(jdbc, "flyway_schema_history where version in ('1','2','3','4','5','6','7','8','9')"))
                .as("no legacy migration may be re-run").isEqualTo(9);
    }

    @Test
    void nonLocalPathRefusesADatabaseInitialisedFromTheLegacyChain() {
        String db = freshDatabase();
        flyway(db, LEGACY).migrate();
        assertThatThrownBy(() -> flyway(db, NON_LOCAL_PATH).migrate()).isInstanceOf(FlywayException.class);
    }

    @Test
    void cleanBaselineAndLegacyChainProduceTheSameSchema() {
        String clean = freshDatabase();
        String legacy = freshDatabase();
        flyway(clean, NON_LOCAL_PATH).migrate();
        flyway(legacy, DEV_PATH).migrate();

        assertThat(structure(jdbc(clean)))
                .as("db/baseline drifted from the V1-V9 chain (or a V10+ migration is not applied to both)")
                .containsExactlyElementsOf(structure(jdbc(legacy)));
    }
}