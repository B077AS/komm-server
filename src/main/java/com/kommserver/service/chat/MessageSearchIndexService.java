package com.kommserver.service.chat;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Makes message search fast: a trigram GIN index on {@code messages.content} lets Postgres answer
 * {@code content ILIKE '%term%'} (any language, partial words, code) without reading the whole
 * channel. {@code ddl-auto=update} can create neither the {@code pg_trgm} extension nor an index
 * with an operator class, so this runs on every startup, like {@link EnumCheckConstraintSyncService};
 * both statements are {@code IF NOT EXISTS}, so after the first boot it is a no-op.
 *
 * <p>Failure is not fatal: search still works, just by scanning the channel's messages.
 * The embedded Postgres runs as the superuser and ships {@code pg_trgm}, so it should not fail.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MessageSearchIndexService {

    static final String INDEX_NAME = "idx_messages_content_trgm";

    private final DataSource dataSource;

    @EventListener(ApplicationReadyEvent.class)
    public void ensureSearchIndex() {
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(true);
            try (Statement st = conn.createStatement()) {
                st.execute("CREATE EXTENSION IF NOT EXISTS pg_trgm");
                if (indexExists(st)) return;
                // Built once, on the first boot with this version (a few seconds on a big history).
                long start = System.nanoTime();
                st.execute("CREATE INDEX IF NOT EXISTS " + INDEX_NAME
                        + " ON messages USING gin (content gin_trgm_ops)");
                log.info("Built message search index in {} ms", (System.nanoTime() - start) / 1_000_000);
            }
        } catch (SQLException e) {
            log.warn("Could not create the message search index; search will scan instead: {}", e.getMessage());
        }
    }

    private static boolean indexExists(Statement st) throws SQLException {
        try (ResultSet rs = st.executeQuery(
                "SELECT 1 FROM pg_indexes WHERE schemaname = current_schema() AND indexname = '" + INDEX_NAME + "'")) {
            return rs.next();
        }
    }
}
