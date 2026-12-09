package com.careflow.serviceops.migration;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class MigrationLayoutTest {

    private static final PathMatchingResourcePatternResolver RESOLVER = new PathMatchingResourcePatternResolver();

    private static final Pattern FIXTURE_INSERT = Pattern.compile(
            "(?is)insert\\s+into\\s+(?:public\\.)?(organizations|users|user_roles|service_sites|assets"
                    + "|technicians|work_orders|work_order_status_history|sla_policies|sla_holidays)\\b");
    private static final Pattern DEMO_EMAIL = Pattern.compile(
            "(?i)@[a-z0-9.-]*(careflow|solstice)\\.(local|demo)");

    private static final String CLEAN = "classpath:db/baseline,classpath:db/schema";
    private static final String WITH_FIXTURES =
            "classpath:db/migration,classpath:db/schema,classpath:db/fixtures";

    private static List<Resource> sql(String dir) throws IOException {
        return Arrays.asList(RESOLVER.getResources("classpath*:" + dir + "/*.sql"));
    }

    private static String text(Resource r) throws IOException {
        return new String(r.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static String flywayLocations(String yml) {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource(yml));
        return yaml.getObject().getProperty("spring.flyway.locations");
    }

    @Test
    void baselineIsExactlyOneV9File() throws IOException {
        assertThat(sql("db/baseline")).extracting(Resource::getFilename)
                .containsExactly("V9__clean_baseline_schema.sql");
    }

    @Test
    void sharedSchemaMigrationsAreVersionedFromV10() throws IOException {
        Pattern p = Pattern.compile("V(\\d+)__.+\\.sql");
        for (Resource r : sql("db/schema")) {
            Matcher m = p.matcher(r.getFilename());
            assertThat(m.matches()).as(r.getFilename() + " must be a versioned migration").isTrue();
            assertThat(Integer.parseInt(m.group(1))).as(r.getFilename()).isGreaterThanOrEqualTo(10);
        }
    }

    @Test
    void fixturesAreRepeatableMigrationsOnly() throws IOException {
        for (Resource r : sql("db/fixtures")) {
            assertThat(r.getFilename()).as("fixtures must be R__ files").startsWith("R__");
        }
    }

    @Test
    void noProfileIsActivatedByDefault() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        assertThat(yaml.getObject().getProperty("spring.profiles.default"))
                .as("demo fixtures must only load when dev/test is selected explicitly").isNull();
        assertThat(yaml.getObject().getProperty("spring.profiles.active")).isNull();
    }

    @Test
    void nonLocalPathsNeverInsertDemoRecords() throws IOException {
        for (String dir : List.of("db/baseline", "db/schema")) {
            for (Resource r : sql(dir)) {
                String body = text(r);
                assertThat(FIXTURE_INSERT.matcher(body).find())
                        .as(dir + "/" + r.getFilename() + " inserts fixture rows; move them to db/fixtures")
                        .isFalse();
                assertThat(DEMO_EMAIL.matcher(body).find())
                        .as(dir + "/" + r.getFilename() + " contains a demo e-mail address")
                        .isFalse();
            }
        }
    }

    @Test
    void profilesPointAtTheExpectedMigrationLocations() {
        assertThat(flywayLocations("application.yml")).isEqualTo(CLEAN);
        assertThat(flywayLocations("application-non-local.yml")).isEqualTo(CLEAN);
        assertThat(flywayLocations("application-dev.yml")).isEqualTo(WITH_FIXTURES);
        assertThat(flywayLocations("application-test.yml")).isEqualTo(WITH_FIXTURES);
    }
}