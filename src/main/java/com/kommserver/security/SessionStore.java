package com.kommserver.security;

import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Who is logged in. A session token is random and means nothing by itself, so nothing the installation hands to a
 * member can be mistaken for something signed with its key, and ending a session is just forgetting it.
 *
 * <p>Sessions don't run out. One ends when its WebSocket closes, when the same member logs in to the same server again,
 * when they stop being a member or are signed out by the hub, and when the installation restarts. So there is at most
 * one per member and server.
 */
@Component
public class SessionStore {

    public record Session(UUID userId, UUID serverId, String publicKey) {}

    private record Member(UUID serverId, UUID userId) {}

    private final SecureRandom random = new SecureRandom();
    private final Map<String, Session> sessions = new HashMap<>();
    private final Map<Member, String> tokens = new HashMap<>();

    public synchronized String open(UUID userId, UUID serverId, String publicKey) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        String previous = tokens.put(new Member(serverId, userId), token);
        if (previous != null) sessions.remove(previous);
        sessions.put(token, new Session(userId, serverId, publicKey));
        return token;
    }

    public synchronized Optional<Session> find(String token) {
        return Optional.ofNullable(sessions.get(token));
    }

    /**
     * Its connection closed, or it may no longer be used.
     *
     * @return false if it had already ended
     */
    public synchronized boolean close(String token) {
        Session session = sessions.remove(token);
        if (session != null) tokens.remove(new Member(session.serverId(), session.userId()), token);
        return session != null;
    }

    /** The open sessions by token, as they are now. */
    public synchronized Map<String, Session> snapshot() {
        return Map.copyOf(sessions);
    }

    /** The user was kicked, banned or left. */
    public synchronized void end(UUID serverId, UUID userId) {
        String token = tokens.remove(new Member(serverId, userId));
        if (token != null) sessions.remove(token);
    }

    public synchronized void endServer(UUID serverId) {
        sessions.values().removeIf(s -> s.serverId().equals(serverId));
        tokens.keySet().removeIf(m -> m.serverId().equals(serverId));
    }

    /**
     * Ends the user's sessions opened with that key, or all of them when it is null.
     *
     * @return the servers they were on
     */
    public synchronized List<UUID> endUser(UUID userId, String publicKey) {
        List<UUID> servers = sessions.values().stream()
                .filter(s -> s.userId().equals(userId) && (publicKey == null || publicKey.equals(s.publicKey())))
                .map(Session::serverId)
                .toList();
        servers.forEach(serverId -> end(serverId, userId));
        return servers;
    }
}
