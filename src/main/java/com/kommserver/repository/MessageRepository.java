package com.kommserver.repository;

import com.kommserver.model.db.Message;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface MessageRepository extends JpaRepository<Message, UUID> {

    // ── Keyset paging on (sent_at, message_id) — used by the channel message window ──
    // The id breaks ties between messages sent in the same microsecond, which a plain
    // sent_at cursor skips.

    @Query("""
    SELECT m FROM Message m
    WHERE m.channelId = :channelId
    ORDER BY m.sentAt DESC, m.messageId DESC
    """)
    List<Message> findLatestInChannel(@Param("channelId") UUID channelId, Pageable pageable);

    @Query("""
    SELECT m FROM Message m
    WHERE m.channelId = :channelId
      AND m.sentAt <= :sentAt
      AND (m.sentAt < :sentAt OR (m.sentAt = :sentAt AND m.messageId < :messageId))
    ORDER BY m.sentAt DESC, m.messageId DESC
    """)
    List<Message> findOlderInChannel(@Param("channelId") UUID channelId,
                                     @Param("sentAt") LocalDateTime sentAt,
                                     @Param("messageId") UUID messageId,
                                     Pageable pageable);

    @Query("""
    SELECT m FROM Message m
    WHERE m.channelId = :channelId
      AND m.sentAt >= :sentAt
      AND (m.sentAt > :sentAt OR (m.sentAt = :sentAt AND m.messageId > :messageId))
    ORDER BY m.sentAt ASC, m.messageId ASC
    """)
    List<Message> findNewerInChannel(@Param("channelId") UUID channelId,
                                     @Param("sentAt") LocalDateTime sentAt,
                                     @Param("messageId") UUID messageId,
                                     Pageable pageable);

    // Load reactions for a batch of messages (the window queries above fetch no collections)
    @Query("""
    SELECT m FROM Message m
    LEFT JOIN FETCH m.reactions
    WHERE m.messageId IN :ids
    """)
    List<Message> findByIdsWithReactions(@Param("ids") List<UUID> ids);

    @Query("SELECT m.messageId FROM Message m WHERE m.channelId = :channelId")
    List<UUID> findMessageIdsByChannelId(@Param("channelId") UUID channelId);

    // One index lookup per channel, however long its history is.
    @Query(value = """
    SELECT latest.* FROM channels c
    CROSS JOIN LATERAL (
        SELECT m.* FROM messages m
        WHERE m.channel_id = c.channel_id
        ORDER BY m.sent_at DESC
        LIMIT 1
    ) latest
    WHERE c.channel_id IN (:channelIds)
    """, nativeQuery = true)
    List<Message> findLatestMessagePerChannel(@Param("channelIds") List<UUID> channelIds);

    @Modifying
    @Query("DELETE FROM Message m WHERE m.channelId = :channelId")
    void deleteByChannelId(@Param("channelId") UUID channelId);

    @Query("SELECT m.messageId FROM Message m WHERE m.serverId = :serverId")
    List<UUID> findMessageIdsByServerId(@Param("serverId") UUID serverId);

    @Modifying
    @Query("DELETE FROM Message m WHERE m.serverId = :serverId")
    void deleteByServerId(@Param("serverId") UUID serverId);
}