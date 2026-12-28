package com.kommserver.websocket.senders;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import com.kommserver.websocket.managers.ClientSessionManager;
import com.kommserver.service.member.PermissionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@Component
@RequiredArgsConstructor
public class ClientMessageSender {

    private final PermissionService permissionService;
    private final LegacyPictureSender legacyPictureSender;

    // serverId → { userId → WebSocketSession }
    private final Map<UUID, Map<UUID, WebSocketSession>> serverSessions = new ConcurrentHashMap<>();

    public void register(UUID serverId, UUID userId, WebSocketSession session) {
        serverSessions.compute(serverId, (k, bucket) -> {
            if (bucket == null) bucket = new ConcurrentHashMap<>();
            bucket.put(userId, session);
            return bucket;
        });
    }

    /** @return false if a newer session had already taken this one's place */
    public boolean unregister(UUID serverId, UUID userId, WebSocketSession session) {
        Map<UUID, WebSocketSession> bucket = serverSessions.get(serverId);
        boolean removed = false;
        if (bucket != null) {
            // Only remove if the registered session is still the one being closed.
            // If a duplicate-session eviction already replaced it, keep the new one.
            removed = bucket.remove(userId, session);
            serverSessions.computeIfPresent(serverId, (k, b) -> b.isEmpty() ? null : b);
        }
        return removed;
    }

    /**
     * Sends to the connected members who may see the channel. What happens inside a channel (messages, edits, typing,
     * reactions, polls) goes through here and never through {@link #broadcastToServer}, which would hand the contents
     * of a hidden channel to everyone.
     */
    public void broadcastToChannelViewers(UUID serverId, UUID channelId, String message) {
        broadcastToChannelViewers(serverId, channelId, message, null);
    }

    /**
     * @param legacy the message with the picture inside, for clients that cannot fetch it themselves (see
     *               {@link ClientSessionManager#fetchesImages}); null if everyone gets the same
     */
    public void broadcastToChannelViewers(UUID serverId, UUID channelId, String message, Supplier<String> legacy) {
        Map<UUID, WebSocketSession> bucket = serverSessions.getOrDefault(serverId, Map.of());
        if (bucket.isEmpty()) return;
        Set<UUID> viewers = permissionService.channelViewers(serverId, channelId);
        TextMessage text = new TextMessage(message);
        List<WebSocketSession> inline = new ArrayList<>();
        for (Map.Entry<UUID, WebSocketSession> entry : bucket.entrySet()) {
            WebSocketSession s = entry.getValue();
            if (!viewers.contains(entry.getKey()) || !s.isOpen()) continue;
            if (legacy != null && !ClientSessionManager.fetchesImages(s)) {
                inline.add(s);
                continue;
            }
            try {
                s.sendMessage(text);
            } catch (Exception e) {
                log.warn("Failed to send to session={}: {}", s.getId(), e.toString());
            }
        }
        if (!inline.isEmpty()) legacyPictureSender.send(inline, legacy);
    }

    public void broadcastToServer(UUID serverId, String message) {
        Map<UUID, WebSocketSession> bucket = serverSessions.getOrDefault(serverId, Map.of());
        // One message object for everyone: its byte form is worked out once, however many receive it.
        TextMessage text = new TextMessage(message);
        bucket.values().forEach(s -> {
            if (s.isOpen()) {
                try {
                    s.sendMessage(text);
                } catch (Exception e) {
                    log.error("Failed to broadcast to session={}", s.getId(), e);
                }
            }
        });
    }

    public void broadcastToServerExcept(UUID serverId, UUID excludedUserId, String message) {
        Map<UUID, WebSocketSession> bucket = serverSessions.getOrDefault(serverId, Map.of());
        TextMessage text = new TextMessage(message);
        bucket.entrySet().stream()
                .filter(entry -> !entry.getKey().equals(excludedUserId))
                .map(Map.Entry::getValue)
                .forEach(s -> {
                    if (s.isOpen()) {
                        try {
                            s.sendMessage(text);
                        } catch (Exception e) {
                            log.error("Failed to broadcast to session={}", s.getId(), e);
                        }
                    }
                });
    }

    public void sendToUser(UUID serverId, UUID userId, String message) {
        Map<UUID, WebSocketSession> bucket = serverSessions.get(serverId);
        if (bucket == null) return;
        WebSocketSession session = bucket.get(userId);
        if (session != null && session.isOpen()) {
            try {
                session.sendMessage(new TextMessage(message));
            } catch (Exception e) {
                log.error("Failed to send to userId={}", userId, e);
            }
        }
    }

    public void closeUserSession(UUID serverId, UUID userId) {
        Map<UUID, WebSocketSession> bucket = serverSessions.get(serverId);
        if (bucket == null) return;
        WebSocketSession session = bucket.get(userId);
        if (session != null && session.isOpen()) {
            try {
                session.close(CloseStatus.NORMAL);
            } catch (Exception e) {
                log.error("Failed to close session for userId={}", userId, e);
            }
        }
    }

    public Set<UUID> getOnlineUserIds(UUID serverId) {
        Map<UUID, WebSocketSession> bucket = serverSessions.get(serverId);
        if (bucket == null) return Collections.emptySet();
        return new HashSet<>(bucket.keySet());
    }

    public int countSessions(UUID serverId) {
        Map<UUID, WebSocketSession> bucket = serverSessions.get(serverId);
        return bucket == null ? 0 : bucket.size();
    }
}