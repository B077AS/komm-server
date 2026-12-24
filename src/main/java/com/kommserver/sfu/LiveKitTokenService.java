package com.kommserver.sfu;

import java.util.Map;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import com.kommserver.websocket.managers.WebrtcRoomsManager;
import io.livekit.server.AccessToken;
import io.livekit.server.RoomJoin;
import io.livekit.server.RoomName;
import io.livekit.server.RoomServiceClient;
import livekit.LivekitModels;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import retrofit2.Response;

import java.io.IOException;
import java.util.UUID;

/**
 * Thin wrapper around the LiveKit server SDK.
 * <p>
 * Responsibilities:
 * 1. Mint a short-lived JWT access token when a user joins a channel.
 * 2. Delete a channel's room when the last user leaves.
 * <p>
 * The token is handed back to the client over the existing Spring WebSocket.
 * The client then connects directly to LiveKit using it — Spring is never
 * in the audio path.
 * <p>
 * Room naming convention: "<serverId>_<channelId>"
 * Participant identity:    "<userId>"
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LiveKitTokenService {

    /**
     * Token TTL. LiveKit checks the token only when the signal connection is opened —
     * an established session outlives it, and every channel join mints a new one — so
     * it only has to cover the gap between CHANNEL_TOKEN and the client's connect.
     * Kept short so a leaked token is useless almost immediately.
     */
    private static final long TOKEN_TTL_MS = 5 * 60 * 1000L; // 5 minutes

    private final SfuLauncher sfuLauncher;
    private final WebrtcRoomsManager webrtcRoomsManager;

    private volatile RoomServiceClient roomClient;

    /** Room deletions under way, by room name. */
    private final Map<String, CompletableFuture<Void>> deletions = new ConcurrentHashMap<>();

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Returns a signed JWT the client can use to join this channel's LiveKit room.
     *
     * @param serverId  Kommserver server UUID
     * @param channelId Kommserver voice channel UUID
     * @param userId    The joining user's UUID (becomes the LiveKit participant identity)
     * @return signed JWT string
     */
    public String issueToken(UUID serverId, UUID channelId, UUID userId) {
        String roomName = roomName(serverId, channelId);
        awaitDeletion(roomName); // the room itself is created by LiveKit when the first participant connects
        return mintToken(roomName, userId.toString(), userId.toString());
    }

    /**
     * Where clients open LiveKit signaling: a path on this server's own API port
     * (https/wss when TLS is on), proxied to the loopback-only LiveKit by
     * {@link LiveKitSignalProxy}.
     */
    public String getLiveKitUrl() {
        return LiveKitSignalProxy.PATH;
    }

    // ── Room management ───────────────────────────────────────────────────────

    /**
     * Deletes the LiveKit room when the last user leaves a voice channel, in the background: this is called from the
     * thread that reads the leaving client's messages. Skipped if someone joined again in the meantime.
     */
    public void deleteRoom(UUID serverId, UUID channelId) {
        String roomName = roomName(serverId, channelId);
        CompletableFuture<Void> deletion = new CompletableFuture<>();
        deletions.put(roomName, deletion);
        Thread.startVirtualThread(() -> {
            try {
                if (webrtcRoomsManager.getUsersInChannel(serverId, channelId).isEmpty()) {
                    roomClient().deleteRoom(roomName).execute();
                    log.debug("[SFU] Room '{}' deleted.", roomName);
                }
            } catch (IOException | RuntimeException e) {
                log.warn("[SFU] Could not delete room '{}': {}", roomName, e.getMessage());
            } finally {
                deletions.remove(roomName, deletion);
                deletion.complete(null);
            }
        });
    }

    /** A deletion still under way would take the room from under a client that is joining it. */
    private void awaitDeletion(String roomName) {
        CompletableFuture<Void> deletion = deletions.get(roomName);
        if (deletion == null) return;
        try {
            deletion.get(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            log.warn("[SFU] Room '{}' is still being deleted; joining anyway", roomName);
        }
    }

    // ── Token minting ─────────────────────────────────────────────────────────

    private String mintToken(String roomName, String identity, String name) {
        AccessToken token = new AccessToken(sfuLauncher.getApiKey(), sfuLauncher.getApiSecret());
        token.setIdentity(identity);
        token.setName(name);
        token.setTtl(TOKEN_TTL_MS);
        token.addGrants(new RoomJoin(true), new RoomName(roomName));
        String jwt = token.toJwt();
        log.debug("[SFU] Token issued for identity={} room={}", identity, roomName);
        return jwt;
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** One client for all calls: each has its own connection pool and threads. */
    private RoomServiceClient roomClient() {
        RoomServiceClient client = roomClient;
        if (client == null) {
            synchronized (this) {
                client = roomClient;
                if (client == null) {
                    client = RoomServiceClient.createClient(
                            sfuLauncher.getInternalBaseUrl(),
                            sfuLauncher.getApiKey(),
                            sfuLauncher.getApiSecret());
                    roomClient = client;
                }
            }
        }
        return client;
    }

    private static String roomName(UUID serverId, UUID channelId) {
        return serverId + "_" + channelId;
    }
}