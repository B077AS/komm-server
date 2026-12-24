package com.kommserver.websocket;

import org.springframework.web.socket.BinaryMessage;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

import java.io.ByteArrayOutputStream;

/**
 * Receives messages in container-buffer sized pieces and hands the wrapped handler whole messages.
 * <p>
 * The container allocates its buffers in full for every connection, so they are kept small (see
 * {@code WebSocketConfig}) and a large message only takes memory while it is actually arriving. The connection to the hub
 * needs it too: a plain WebSocket client limits a message to 8 KB, which the sync recap sent on every connect outgrows.
 */
public class PartialMessageHandler extends WebSocketHandlerDecorator {

    private static final String TEXT = PartialMessageHandler.class.getName() + ".text";
    private static final String BINARY = PartialMessageHandler.class.getName() + ".binary";

    private final int maxMessageSize;

    /** @param maxMessageSize largest accepted message, in characters (text) or bytes (binary) */
    public PartialMessageHandler(WebSocketHandler delegate, int maxMessageSize) {
        super(delegate);
        this.maxMessageSize = maxMessageSize;
    }

    @Override
    public boolean supportsPartialMessages() {
        return true;
    }

    // The pieces of one connection arrive one after another, so the buffers need no locking.
    @Override
    public void handleMessage(WebSocketSession session, WebSocketMessage<?> message) throws Exception {
        if (message instanceof TextMessage text) {
            handleText(session, text);
        } else if (message instanceof BinaryMessage binary) {
            handleBinary(session, binary);
        } else {
            super.handleMessage(session, message);
        }
    }

    private void handleText(WebSocketSession session, TextMessage piece) throws Exception {
        StringBuilder parts = (StringBuilder) session.getAttributes().get(TEXT);
        if (refused(session, TEXT, (parts == null ? 0 : parts.length()) + piece.getPayload().length())) return;
        if (parts == null) {
            if (piece.isLast()) {
                super.handleMessage(session, piece);
                return;
            }
            parts = new StringBuilder();
            session.getAttributes().put(TEXT, parts);
        }
        parts.append(piece.getPayload());
        if (piece.isLast()) {
            session.getAttributes().remove(TEXT);
            super.handleMessage(session, new TextMessage(parts));
        }
    }

    private void handleBinary(WebSocketSession session, BinaryMessage piece) throws Exception {
        ByteArrayOutputStream parts = (ByteArrayOutputStream) session.getAttributes().get(BINARY);
        if (refused(session, BINARY, (parts == null ? 0 : parts.size()) + piece.getPayloadLength())) return;
        if (parts == null) {
            if (piece.isLast()) {
                super.handleMessage(session, piece);
                return;
            }
            parts = new ByteArrayOutputStream();
            session.getAttributes().put(BINARY, parts);
        }
        byte[] bytes = new byte[piece.getPayload().remaining()];
        piece.getPayload().get(bytes);
        parts.writeBytes(bytes);
        if (piece.isLast()) {
            session.getAttributes().remove(BINARY);
            super.handleMessage(session, new BinaryMessage(parts.toByteArray()));
        }
    }

    private boolean refused(WebSocketSession session, String attribute, int length) throws Exception {
        // What is left of a refused message still arrives after the close: it must not be taken for a new one.
        if (!session.isOpen()) return true;
        if (length <= maxMessageSize) return false;
        session.getAttributes().remove(attribute);
        session.close(CloseStatus.TOO_BIG_TO_PROCESS);
        return true;
    }
}
