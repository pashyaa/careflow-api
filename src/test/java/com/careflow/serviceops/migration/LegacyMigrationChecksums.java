package com.careflow.serviceops.migration;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.CRC32;

/** Flyway checksums (CRC32 over lines, line-ending independent) of the applied legacy migrations. */
final class LegacyMigrationChecksums {

    static final Map<String, Integer> EXPECTED = Map.of(
            "1", 699132311,
            "2", -2030316549,
            "3", -1343995400,
            "4", 1634831332,
            "5", 1605119993,
            "6", 620147830,
            "7", 1413912647,
            "8", 1359785061,
            "9", 2065037431);

    private LegacyMigrationChecksums() {
    }

    /** Same algorithm as Flyway's ChecksumCalculator for SQL migrations. */
    static int checksum(InputStream in) throws IOException {
        CRC32 crc = new CRC32();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line = reader.readLine();
            if (line != null) {
                if (line.startsWith("\uFEFF")) {
                    line = line.substring(1);
                }
                do {
                    crc.update(line.getBytes(StandardCharsets.UTF_8));
                } while ((line = reader.readLine()) != null);
            }
        }
        return (int) crc.getValue();
    }
}