package com.kommserver.security;

import com.kommserver.service.auth.DeviceKeyVerifier;
import com.kommserver.websocket.senders.ClientMessageSender;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * The hub tells an installation when a device is signed out, but only while the two are connected. Whenever the
 * connection comes back, the hub is asked again about every open session.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionRecheck {

    private final SessionStore sessionStore;
    private final DeviceKeyVerifier deviceKeyVerifier;
    private final ClientMessageSender clientMessageSender;

    /** Returns at once: the answers arrive on the hub connection's own thread, which must stay free. */
    public void start() {
        Thread.ofVirtual().name("session-recheck").start(this::recheck);
    }

    private void recheck() {
        for (var entry : sessionStore.snapshot().entrySet()) {
            SessionStore.Session session = entry.getValue();
            try {
                if (!deviceKeyVerifier.isRegistered(session.serverId(), session.userId(), session.publicKey())
                        && sessionStore.close(entry.getKey())) {
                    log.info("Ended a session the hub no longer accepts: userId={} serverId={}",
                            session.userId(), session.serverId());
                    clientMessageSender.closeUserSession(session.serverId(), session.userId());
                }
            } catch (RuntimeException e) {
                // The hub is gone again; the next reconnect asks once more
                log.warn("Could not recheck the open sessions: {}", e.getMessage());
                return;
            }
        }
    }
}
