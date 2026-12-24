package com.kommserver.websocket;

import com.kommserver.websocket.managers.ClientSessionManager;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

/**
 * Hands the wrapped handler a {@link SerializedSession} in every callback, so whatever it stores or sends on is
 * safe to use from any thread. The same instance is passed for the whole life of a connection.
 */
public class SerializedSendHandler extends WebSocketHandlerDecorator {

    /** Older clients get pictures inside messages: a 50 MB file is about 67 million characters as base64. */
    private static final long LEGACY_QUEUE_LIMIT = 96L * 1024 * 1024;

    private static final String ATTRIBUTE = SerializedSendHandler.class.getName() + ".session";

    public SerializedSendHandler(WebSocketHandler delegate) {
        super(delegate);
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) throws Exception {
        SerializedSession serialized = new SerializedSession(session,
                ClientSessionManager.fetchesImages(session) ? SerializedSession.DEFAULT_QUEUE_LIMIT : LEGACY_QUEUE_LIMIT);
        session.getAttributes().put(ATTRIBUTE, serialized);
        super.afterConnectionEstablished(serialized);
    }

    @Override
    public void handleMessage(WebSocketSession session, WebSocketMessage<?> message) throws Exception {
        super.handleMessage(serialized(session), message);
    }

    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) throws Exception {
        super.handleTransportError(serialized(session), exception);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
        super.afterConnectionClosed(serialized(session), closeStatus);
    }

    private static WebSocketSession serialized(WebSocketSession session) {
        return session.getAttributes().get(ATTRIBUTE) instanceof WebSocketSession s ? s : session;
    }
}
