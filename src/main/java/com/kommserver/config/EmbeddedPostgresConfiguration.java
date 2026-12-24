package com.kommserver.config;

import com.zaxxer.hikari.HikariDataSource;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.File;
import java.io.IOException;

@Slf4j
@Configuration
public class EmbeddedPostgresConfiguration {

    /**
     * The embedded database behind a connection pool, sized by {@code spring.datasource.hikari.*}. What zonky returns
     * is not pooled: every query would connect, authenticate and start a new PostgreSQL process.
     */
    @Bean(destroyMethod = "close")
    @ConfigurationProperties("spring.datasource.hikari")
    public HikariDataSource dataSource() throws IOException {

        File dataDir = DataDir.resolve("komm-postgres-data").toFile();
        // Where the Postgres binaries are unpacked: next to the data, not in /tmp (where a tmp cleaner can remove them
        // from under a running server, and where they were never part of the installation).
        File binaries = DataDir.resolve("pg-runtime").toFile();

        EmbeddedPostgres postgres = EmbeddedPostgres.builder()
                //.setPort(0) // Port 0 = automatically find an available port
                .setPort(5555)
                .setOverrideWorkingDirectory(binaries)
                .setDataDirectory(dataDir)
                .setCleanDataDirectory(false)
                .setServerConfig("listen_addresses", "localhost")
                .setServerConfig("lc_messages", "C")
                // zonky is made for tests and turns fsync off, which can leave the database unusable after a power cut.
                // Commits still do not wait for the disk (its synchronous_commit=off): a crash can lose the last
                // moments, never the database.
                .setServerConfig("fsync", "on")
                .setServerConfig("max_connections", "40")
                // The queries here are all short: compiling one costs more than running it.
                .setServerConfig("jit", "off")
                .start();

        log.debug("PostgreSQL started on port: {}", postgres.getPort());
        HikariDataSource pool = new HikariDataSource();
        pool.setDataSource(postgres.getDatabase("postgres", "postgres"));
        pool.setPoolName("KommHikariPool");
        return pool;
    }
}