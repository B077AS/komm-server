package com.kommserver.websocket.security;

import com.kommserver.security.SessionStore;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.server.HandshakeInterceptor;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Validates the Bearer token from the {@code Authorization} header before the
 * WebSocket handshake completes.  On success, the resolved {@code userId} is
 * stored in the session attributes so every downstream handler can read it
 * without looking at the token again.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthHandshakeInterceptor implements HandshakeInterceptor {

    public static final String ATTR_USER_ID = "userId";
    public static final String ATTR_SERVER_ID = "serverId";
    public static final String ATTR_TOKEN = "token";
    public static final String ATTR_FETCHES_IMAGES = "fetchesImages";

    /** {@code fetch}: the client downloads pictures itself. Without it, they are put inside the messages. */
    private static final String IMAGES_HEADER = "X-Komm-Images";

    private final SessionStore sessionStore;

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler wsHandler, Map<String, Object> attributes) {
        List<String> authHeaders = request.getHeaders().get("Authorization");
        if (authHeaders == null || authHeaders.isEmpty()) {
            log.warn("WS handshake rejected — missing Authorization header");
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }

        String header = authHeaders.get(0);
        if (!header.startsWith("Bearer ")) {
            log.warn("WS handshake rejected — malformed Authorization header");
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }

        Optional<SessionStore.Session> session = sessionStore.find(header.substring(7));
        if (session.isEmpty()) {
            log.warn("WS handshake rejected — unknown or expired session");
            response.setStatusCode(HttpStatus.UNAUTHORIZED);
            return false;
        }
        attributes.put(ATTR_USER_ID, session.get().userId());
        attributes.put(ATTR_SERVER_ID, session.get().serverId());
        attributes.put(ATTR_TOKEN, header.substring(7));
        attributes.put(ATTR_FETCHES_IMAGES, "fetch".equals(request.getHeaders().getFirst(IMAGES_HEADER)));
        return true;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler wsHandler, Exception exception) {
    }
}