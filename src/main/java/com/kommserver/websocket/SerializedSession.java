package com.kommserver.websocket;

import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.SessionLimitExceededException;

import java.io.IOException;

/**
 * A WebSocket session that any thread may send on.
 * <p>
 * A container session takes one message at a time: a second thread writing while a send is in progress gets
 * {@code IllegalStateException} ({@code TEXT_PARTIAL_WRITING}) and its message is lost. Here sends are queued and
 * go out in order instead.
 */
public class SerializedSession extends ConcurrentWebSocketSessionDecorator {

    private static final int SEND_TIME_LIMIT_MS = 30_000;
    /** Room for an inline image attachment (a 50 MB file is about 67 MB as base64) with other messages behind it. */
    private static final int SEND_BUFFER_LIMIT = 128 * 1024 * 1024;

    public SerializedSession(WebSocketSession delegate) {
        super(delegate, SEND_TIME_LIMIT_MS, SEND_BUFFER_LIMIT);
    }

    @Override
    public void sendMessage(WebSocketMessage<?> message) throws IOException {
        try {
            super.sendMessage(message);
        } catch (SessionLimitExceededException e) {
            // Everything sent after this would be dropped silently, so close and let the peer reconnect.
            try {
                close(e.getStatus());
            } catch (IOException ignored) {
            }
            throw e;
        }
    }
}
