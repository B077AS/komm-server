package com.kommserver.websocket;

import java.util.concurrent.CompletableFuture;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.adapter.NativeWebSocketSession;
import org.springframework.web.socket.handler.SessionLimitExceededException;
import org.springframework.web.socket.handler.WebSocketSessionDecorator;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A WebSocket session that any thread may send on, and whose sends do not wait for the network.
 * <p>
 * A container session takes one message at a time, so messages are queued and go out in order. Text is written with
 * the container's asynchronous API: when the peer reads slowly its messages wait in its own queue, and the thread that
 * sent them carries on. A broadcast therefore costs the same however slow one of its receivers is, and no thread is
 * tied up per connection.
 */
public class SerializedSession extends WebSocketSessionDecorator {

    /** A single message that takes longer than this to leave means the peer is gone. */
    private static final int SEND_TIME_LIMIT_MS = 30_000;

    /** Characters that may wait for a peer that reads slower than it is sent to. */
    public static final long DEFAULT_QUEUE_LIMIT = 8L * 1024 * 1024;

    private final long queueLimit;
    private final RemoteEndpoint.Async async;

    private final Object lock = new Object();
    /** @param sent completed once the message has left, or exceptionally if it never will */
    private record Entry(WebSocketMessage<?> message, CompletableFuture<Void> sent) {
    }

    private final ArrayDeque<Entry> queue = new ArrayDeque<>(); // guarded by lock
    private long queued;                // guarded by lock
    private boolean writing;            // guarded by lock: someone is responsible for emptying the queue
    private volatile CloseStatus closing; // set once; nothing is accepted after it

    public SerializedSession(WebSocketSession delegate) {
        this(delegate, DEFAULT_QUEUE_LIMIT);
    }

    public SerializedSession(WebSocketSession delegate, long queueLimit) {
        super(delegate);
        this.queueLimit = queueLimit;
        Session container = delegate instanceof NativeWebSocketSession n ? n.getNativeSession(Session.class) : null;
        this.async = container != null ? container.getAsyncRemote() : null;
        if (async != null) async.setSendTimeout(SEND_TIME_LIMIT_MS);
    }

    @Override
    public boolean isOpen() {
        return closing == null && super.isOpen();
    }

    /** Queues the message; it is dropped if the session is closed or closing. */
    @Override
    public void sendMessage(WebSocketMessage<?> message) throws IOException {
        enqueue(new Entry(message, null));
    }

    /** Like {@link #sendMessage}, telling when the message has left. */
    public CompletableFuture<Void> send(WebSocketMessage<?> message) throws IOException {
        Entry entry = new Entry(message, new CompletableFuture<>());
        if (!enqueue(entry)) entry.sent().completeExceptionally(new IOException("The session is closed"));
        return entry.sent();
    }

    private boolean enqueue(Entry entry) throws IOException {
        WebSocketMessage<?> message = entry.message();
        if (!super.isOpen()) return false;
        boolean overflow = false;
        synchronized (lock) {
            if (closing != null) return false;
            // One message is always accepted, whatever its size.
            if (queued > 0 && queued + size(message) > queueLimit) {
                overflow = true;
                closing = CloseStatus.SESSION_NOT_RELIABLE;
                dropQueue();
            } else {
                queue.add(entry);
                queued += size(message);
                if (writing) return true;
                writing = true;
            }
        }
        if (overflow) {
            // Everything sent after this would be lost silently, so close and let the peer reconnect.
            // The container first waits for the write that is stuck, so not on this thread: it is serving someone else.
            Thread.startVirtualThread(() -> closeNow(CloseStatus.SESSION_NOT_RELIABLE));
            throw new SessionLimitExceededException(
                    "The peer reads too slowly: over " + queueLimit + " characters are waiting for it",
                    CloseStatus.SESSION_NOT_RELIABLE);
        }
        drain();
        return true;
    }

    /** Call with the lock held. */
    private void dropQueue() {
        for (Entry entry : queue) {
            if (entry.sent() != null) entry.sent().completeExceptionally(new IOException("The session is closed"));
        }
        queue.clear();
        queued = 0;
    }

    @Override
    public void close() throws IOException {
        close(CloseStatus.NORMAL);
    }

    /** Closes once everything already queued has gone out (a goodbye message must arrive before the close). */
    @Override
    public void close(CloseStatus status) throws IOException {
        synchronized (lock) {
            if (closing != null) return;
            closing = status;
            if (writing) return; // whoever is writing closes after the last message
            writing = true;
        }
        drain();
    }

    private void drain() {
        while (true) {
            Entry next;
            synchronized (lock) {
                next = queue.poll();
                if (next == null && closing == null) {
                    writing = false;
                    return;
                }
                if (next != null) queued -= size(next.message());
            }
            if (next == null) { // closing: "writing" stays set, so nothing follows
                closeNow(closing);
                return;
            }
            if (!write(next)) return;
        }
    }

    /** @return true if the message is out already; false if its completion will continue the queue (or it failed) */
    private boolean write(Entry entry) {
        WebSocketMessage<?> message = entry.message();
        try {
            if (async == null || !(message instanceof TextMessage text)) {
                getDelegate().sendMessage(message);
                if (entry.sent() != null) entry.sent().complete(null);
                return true;
            }
            // Completion can come during the call, on this thread, or later on another one. Whichever of the two gets
            // here second continues, so a long queue neither recurses nor stalls.
            AtomicBoolean first = new AtomicBoolean();
            async.sendText(text.getPayload(), result -> {
                if (entry.sent() != null) {
                    if (result.isOK()) entry.sent().complete(null);
                    else entry.sent().completeExceptionally(result.getException());
                }
                if (!result.isOK()) {
                    fail();
                } else if (!first.compareAndSet(false, true)) {
                    drain();
                }
            });
            return !first.compareAndSet(false, true);
        } catch (IOException | RuntimeException e) {
            if (entry.sent() != null) entry.sent().completeExceptionally(e);
            fail();
            return false;
        }
    }

    private void fail() {
        CloseStatus status;
        synchronized (lock) {
            if (closing == null) closing = CloseStatus.SESSION_NOT_RELIABLE;
            status = closing;
            dropQueue();
        }
        closeNow(status);
    }

    private void closeNow(CloseStatus status) {
        try {
            getDelegate().close(status);
        } catch (IOException | RuntimeException _) {
            // it is gone already
        }
    }

    private static long size(WebSocketMessage<?> message) {
        return message instanceof TextMessage text ? text.getPayload().length() : message.getPayloadLength();
    }
}
