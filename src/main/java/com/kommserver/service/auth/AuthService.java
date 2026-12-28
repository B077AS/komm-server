package com.kommserver.service.auth;

import com.kommserver.model.db.Installation;
import com.kommserver.model.dto.request.LoginInstallationRequest;
import com.kommserver.model.dto.response.AuthResponse;
import com.kommserver.repository.InstallationRepository;
import com.kommserver.repository.ServerBanRepository;
import com.kommserver.repository.ServerMemberRepository;
import com.kommserver.repository.ServerRepository;
import com.kommserver.security.LoginChallenges;
import com.kommserver.security.SessionStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Logs a client in by having it prove it holds a key that the hub knows to be the user's. Nothing the client sends
 * can be used again: the signature covers a nonce of ours that works once, and names this installation.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AuthService {

    private final LoginChallenges challenges;
    private final SessionStore sessionStore;
    private final DeviceKeyVerifier deviceKeyVerifier;
    private final InstallationRepository installationRepository;
    private final ServerRepository serverRepository;
    private final ServerMemberRepository serverMemberRepository;
    private final ServerBanRepository serverBanRepository;

    public AuthResponse login(LoginInstallationRequest request) {
        UUID userId = request.getUserId();
        UUID serverId = request.getServerId();
        if (userId == null || serverId == null || request.getPublicKey() == null
                || request.getNonce() == null || request.getSignature() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Incomplete login request");
        }

        if (!challenges.consume(request.getNonce())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unknown or expired challenge");
        }
        if (!signatureMatches(request, resolveOwnInstallationId())) {
            log.warn("Login rejected: bad signature for userId={}", userId);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid signature");
        }

        requireMayJoin(userId, serverId);
        if (!deviceKeyVerifier.isRegistered(serverId, userId, request.getPublicKey())) {
            log.warn("Login rejected: the hub does not know this key for userId={}", userId);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "The hub does not recognise this device");
        }
        // Again: a kick or ban can have arrived while the hub was being asked.
        requireMayJoin(userId, serverId);

        log.info("Logged in userId={} serverId={}", userId, serverId);
        return AuthResponse.builder()
                .accessToken(sessionStore.open(userId, serverId, request.getPublicKey()))
                .tokenType("Bearer")
                .build();
    }

    private void requireMayJoin(UUID userId, UUID serverId) {
        boolean open = serverRepository.findById(serverId)
                .map(s -> !Boolean.TRUE.equals(s.getPendingDeletion()))
                .orElse(false);
        if (!open) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Server not found in this installation");
        }
        if (serverBanRepository.existsByServerIdAndUserId(serverId, userId)) {
            log.warn("Login rejected: userId={} is banned from serverId={}", userId, serverId);
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You are banned from this server");
        }
        if (!serverMemberRepository.existsByServerIdAndUserId(serverId, userId)) {
            log.warn("Login rejected: userId={} is not a member of serverId={}", userId, serverId);
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "User is not a member of this server");
        }
    }

    /** What the client signs. The client builds the same text, see its {@code InstallationAuth}. */
    static byte[] signedMessage(UUID installationId, UUID serverId, UUID userId, String nonce) {
        return String.join("\n", "komm-login-v1",
                        installationId.toString(), serverId.toString(), userId.toString(), nonce)
                .getBytes(StandardCharsets.UTF_8);
    }

    private boolean signatureMatches(LoginInstallationRequest request, UUID installationId) {
        try {
            PublicKey key = KeyFactory.getInstance("Ed25519").generatePublic(
                    new X509EncodedKeySpec(Base64.getDecoder().decode(request.getPublicKey())));
            Signature verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(signedMessage(installationId, request.getServerId(), request.getUserId(),
                    request.getNonce()));
            return verifier.verify(Base64.getDecoder().decode(request.getSignature()));
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            return false;
        }
    }

    private UUID resolveOwnInstallationId() {
        List<Installation> installations = installationRepository.findAll();

        if (installations.size() > 1) {
            throw new IllegalStateException(
                    "Data integrity error: found " + installations.size() +
                            " installation records, expected at most 1.");
        }

        if (installations.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Installation not registered with hub yet");
        }

        return installations.get(0).getInstallationId();
    }
}
