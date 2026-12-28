package com.kommserver.websocket;

import java.util.UUID;
import java.time.Duration;
import java.net.http.HttpResponse;
import java.net.http.HttpRequest;
import java.net.http.HttpClient;
import com.kommserver.security.InstallationSigner;
import com.google.gson.JsonObject;
import com.google.gson.Gson;
import com.kommserver.config.AppVersionProvider;
import com.kommserver.model.db.Installation;
import com.kommserver.repository.InstallationRepository;
import com.kommserver.security.TlsMaterialService;
import com.kommserver.websocket.managers.HubSessionManager;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.*;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;

import java.net.URI;

@Slf4j
@Component
@RequiredArgsConstructor
public class HubConnector {

    /** The sync recap grows with the member count (roughly 200 characters a member). */
    private static final int MAX_HUB_MESSAGE_CHARS = 64 * 1024 * 1024;

    private final InstallationRepository installationRepository;
    private final HubSessionManager hubSessionManager;
    private final ReconnectScheduler reconnectScheduler;
    private final InstallationSigner installationSigner;
    private final Gson gson;
    private final TlsMaterialService tlsMaterialService;
    private final AppVersionProvider appVersionProvider;

    @Value("${websocket.url}")
    private String hubWsUrl;

    @Value("${api.url}")
    private String hubApiUrl;

    private final HttpClient httpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private WebSocketSession session;

    @PostConstruct
    public void init() {
        reconnectScheduler.setConnectAction(this::connect);
    }

    public void connect() {
        Installation installation = installationRepository.findAll()
                .stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("No installation record found"));

        UUID installationId = installation.getInstallationId();
        String nonce;
        String signature;
        try {
            nonce = requestChallenge(installationId);
            signature = installationSigner.signHubChallenge(installationId, nonce);
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            log.error("Hub connection failed: {}", e.getMessage());
            reconnectScheduler.scheduleReconnect();
            return;
        }

        WebSocketHttpHeaders headers = new WebSocketHttpHeaders();
        headers.add("X-Installation-Id", installationId.toString());
        headers.add("X-Challenge", nonce);
        headers.add("X-Signature", signature);
        // Tells the hub whether app clients should reach us via wss:// or ws://
        headers.add("X-Tls-Enabled", String.valueOf(tlsMaterialService.isServingTls()));
        // Diagnostic info only - lets the status page correlate outages with a specific OS/release.
        headers.add("X-Os-Info", osInfo());
        headers.add("X-Server-Version", appVersionProvider.getVersion());

        StandardWebSocketClient client = new StandardWebSocketClient();
        client.execute(new PartialMessageHandler(hubSessionManager, MAX_HUB_MESSAGE_CHARS), headers, URI.create(hubWsUrl))
                .thenAccept(s -> {
                    this.session = s;
                    log.info("Connected to hub at {}", hubWsUrl);
                })
                .exceptionally(e -> {
                    log.error("Hub connection failed: {}", e.getMessage());
                    reconnectScheduler.scheduleReconnect();
                    return null;
                });
    }

    private String requestChallenge(UUID installationId) throws Exception {
        JsonObject body = new JsonObject();
        body.addProperty("installationId", installationId.toString());
        HttpRequest request = HttpRequest.newBuilder(URI.create(hubApiUrl + "/api/installations/challenge"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(gson.toJson(body)))
                .build();
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("The hub gave no challenge: HTTP " + response.statusCode());
        }
        return gson.fromJson(response.body(), JsonObject.class).get("nonce").getAsString();
    }

    public boolean isConnected() {
        return session != null && session.isOpen();
    }

    private String osInfo() {
        return System.getProperty("os.name") + " " + System.getProperty("os.version")
                + " (" + System.getProperty("os.arch") + ")";
    }
}