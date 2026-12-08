package com.careflow.serviceops.migration;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

class LegacyMigrationChecksumTest {

    @Test
    void legacyMigrationsV1ToV9AreFrozenAndUnchanged() throws IOException {
        Pattern name = Pattern.compile("V(\\d+)__.*\\.sql");
        Map<String, Integer> actual = new TreeMap<>();
        for (Resource r : new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/*.sql")) {
            Matcher m = name.matcher(r.getFilename());
            assertThat(m.matches()).as("unexpected file in frozen legacy folder: " + r.getFilename()).isTrue();
            try (InputStream in = r.getInputStream()) {
                actual.put(m.group(1), LegacyMigrationChecksums.checksum(in));
            }
        }
        assertThat(actual)
                .as("db/migration is frozen: never edit V1-V9 and never add files there (use db/schema)")
                .isEqualTo(LegacyMigrationChecksums.EXPECTED);
    }
}