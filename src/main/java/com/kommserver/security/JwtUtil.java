package com.kommserver.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.kommserver.config.DataDir;
import com.kommserver.model.db.Installation;
import com.kommserver.repository.InstallationRepository;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.*;
import java.security.*;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.UUID;

@Slf4j
@Component
@RequiredArgsConstructor
public class JwtUtil {

    private final InstallationRepository installationRepository;

    @Value("${jwt.issuer}")
    private String issuer;

    @Value("${jwt.access-token.expiration}")
    private long accessTokenExpiration;

    @Value("${jwt.refresh-token.expiration}")
    private long refreshTokenExpiration;

    @Value("${jwt.keys.directory}")
    private String keysDirectory;

    @Value("${jwt.keys.private}")
    private String privateKeyFile;

    @Value("${jwt.keys.public}")
    private String publicKeyFile;

    // ── Hub keys (loaded from DB / set manually) ──────────────────────────────
    private volatile PublicKey hubPublicKey;

    // ── Own keypair — persisted across restarts ───────────────────────────────
    private PrivateKey localPrivateKey;
    private PublicKey localPublicKey;

    @PostConstruct
    public void init() {
        Security.addProvider(new BouncyCastleProvider());

        try {
            KeyPair local = loadOrGenerateKeyPair();
            this.localPrivateKey = local.getPrivate();
            this.localPublicKey = local.getPublic();
        } catch (Exception e) {
            throw new RuntimeException("Failed to load or generate installation key pair", e);
        }

        // Try to load hub-issued keys from DB
        List<Installation> rows = installationRepository.findAll();
        if (rows.size() == 1) {
            Installation inst = rows.get(0);
            try {
                this.hubPublicKey = InstallationKeys.readPublicKey(new StringReader(inst.getHubPublicKey()));
                log.info("Hub key loaded from DB for installation {}", inst.getInstallationId());
            } catch (Exception e) {
                log.warn("DB row found but keys could not be loaded — call loadInstallationKeys() manually", e);
            }
        } else {
            log.info("No installation row found — hub keys not loaded yet");
        }
    }

    // The key pair is shared with the activation that runs before Spring starts (PreBootActivation), which
    // generates it on a first start so that the CSR it sends to the hub is signed by the very same key.
    private KeyPair loadOrGenerateKeyPair() throws Exception {
        return InstallationKeys.loadOrGenerate(
                DataDir.resolve(keysDirectory), DataDir.resolve(privateKeyFile), DataDir.resolve(publicKeyFile));
    }

    /**
     * Short-lived token (30 s) signed with the installation's own private key.
     * The hub verifies it using the public key embedded in the stored certificate,
     * proving the connecting party holds the corresponding private key.
     */
    public String generateConnectToken(UUID installationId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(issuer)
                .subject(installationId.toString())
                .claim("type", "connect")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(30, ChronoUnit.SECONDS)))
                .signWith(localPrivateKey, Jwts.SIG.ES384)
                .compact();
    }

    public String generateAccessToken(UUID userId, String email, UUID serverId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(issuer)
                .subject(email)
                .claim("userId", userId.toString())
                .claim("serverId", serverId.toString())
                .claim("type", "access")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(accessTokenExpiration, ChronoUnit.SECONDS)))
                .signWith(localPrivateKey, Jwts.SIG.ES384)
                .compact();
    }

    public String generateRefreshToken(UUID userId, String email, UUID serverId) {
        Instant now = Instant.now();
        return Jwts.builder()
                .issuer(issuer)
                .subject(email)
                .claim("userId", userId.toString())
                .claim("serverId", serverId.toString())
                .claim("type", "refresh")
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(refreshTokenExpiration, ChronoUnit.SECONDS)))
                .signWith(localPrivateKey, Jwts.SIG.ES384)
                .compact();
    }

    // ── Token validation ──────────────────────────────────────────────────────

    /**
     * Access tokens whose signature was already checked. Clients send the same token with every request and an ES384
     * check is the most expensive part of a small one. Only the signature check is skipped: expiry is still looked at
     * every time. Rejected tokens are not remembered, and the size limit keeps it small whatever is sent.
     */
    private final Cache<String, Claims> verifiedAccessTokens = Caffeine.newBuilder()
            .maximumSize(5_000)
            .expireAfterWrite(Duration.ofMinutes(10))
            .build();

    public Claims validateLocalToken(String token) {
        return Jwts.parser()
                .verifyWith(localPublicKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    /**
     * A token that may open the API or the WebSocket. Refresh and connect tokens are signed with the
     * same key, so the signature alone is not enough: the {@code type} claim has to say "access".
     */
    public Claims validateAccessToken(String token) {
        Claims known = verifiedAccessTokens.getIfPresent(token);
        if (known != null) {
            if (known.getExpiration() != null && known.getExpiration().after(new Date())) return known;
            verifiedAccessTokens.invalidate(token); // expired since: the full check below reports it
        }
        Claims claims = validateLocalToken(token);
        if (!TokenType.ACCESS.name().equalsIgnoreCase(claims.get("type", String.class))) {
            throw new JwtException("Not an access token");
        }
        verifiedAccessTokens.put(token, claims);
        return claims;
    }

    public Claims validateHubToken(String token) {
        requireHubPublicKey();
        return Jwts.parser()
                .verifyWith(hubPublicKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public UUID extractUserId(String token) {
        Claims claims = validateAccessToken(token);
        return UUID.fromString(claims.get("userId", String.class));
    }

    public UUID extractServerId(String token) {
        Claims claims = validateAccessToken(token);
        return UUID.fromString(claims.get("serverId", String.class));
    }

    public void setHubPublicKeyFromPem(String pem) {
        try {
            this.hubPublicKey = InstallationKeys.readPublicKey(new StringReader(pem));
            log.info("Hub public key set from PEM");
        } catch (Exception e) {
            throw new RuntimeException("Failed to set hub public key from PEM", e);
        }
    }

    private void requireHubPublicKey() {
        if (hubPublicKey == null)
            throw new IllegalStateException("Hub public key not loaded — register with hub first");
    }

    public enum TokenType {
        ACCESS, REFRESH
    }
}
