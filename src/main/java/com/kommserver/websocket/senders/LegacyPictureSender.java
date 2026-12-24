package com.kommserver.websocket.senders;

import com.kommserver.websocket.SerializedSession;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Sends messages with a picture inside to the clients that cannot fetch it themselves, one client after the other.
 * <p>
 * Sent to all of them at once, the copies share the line and all arrive at the very end, and nothing else (pings
 * included) gets through to anyone until then. In turn, each client is only held up by its own copy. A message sent
 * meanwhile can arrive before the picture. Can be removed once no client without picture fetching is left.
 */
@Slf4j
@Component
public class LegacyPictureSender {

    /** A client that takes longer than this gets the rest in its own time, while the next one is served. */
    private static final int WAIT_SECONDS = 5;

    private final ExecutorService sender = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("legacy-pictures").factory());

    /** @param message built when its turn comes, once for all of them */
    public void send(List<WebSocketSession> sessions, Supplier<String> message) {
        sender.execute(() -> {
            TextMessage text = null;
            for (WebSocketSession session : sessions) {
                if (!session.isOpen()) continue;
                try {
                    if (text == null) text = new TextMessage(message.get());
                    if (session instanceof SerializedSession s) {
                        s.send(text).get(WAIT_SECONDS, TimeUnit.SECONDS);
                    } else {
                        session.sendMessage(text);
                    }
                } catch (InterruptedException e) {
                    return; // shutting down
                } catch (Exception e) {
                    log.debug("Picture for session={} not sent yet: {}", session.getId(), e.toString());
                }
            }
        });
    }

    @PreDestroy
    void stop() {
        sender.shutdownNow();
    }
}
