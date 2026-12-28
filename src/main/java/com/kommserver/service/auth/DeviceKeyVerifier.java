package com.kommserver.service.auth;

import com.kommserver.websocket.messages.WsMessageType;
import com.kommserver.websocket.messages.payloads.auth.DeviceKeyCheckRequestPayload;
import com.kommserver.websocket.senders.HubMessageSender;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Asks the hub whether a key really is the one the user's client registered. */
@Slf4j
@Service
@RequiredArgsConstructor
public class DeviceKeyVerifier {

    private static final int TIMEOUT_MS = 5000;

    private final HubMessageSender hubMessageSender;
    private final Map<String, CompletableFuture<Boolean>> pending = new ConcurrentHashMap<>();

    public boolean isRegistered(UUID serverId, UUID userId, String publicKey) {
        String correlationId = UUID.randomUUID().toString();
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        pending.put(correlationId, answer);
        try {
            hubMessageSender.send(WsMessageType.DEVICE_KEY_CHECK_REQUEST,
                    new DeviceKeyCheckRequestPayload(correlationId, serverId, userId, publicKey));
            return answer.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            log.warn("The hub did not answer a device key check");
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Could not reach the hub");
        } catch (ExecutionException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Interrupted");
        } finally {
            pending.remove(correlationId);
        }
    }

    public void complete(String correlationId, boolean valid) {
        CompletableFuture<Boolean> answer = pending.get(correlationId);
        if (answer != null) answer.complete(valid);
    }
}
