package com.kommserver.model.dto.request;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LoginInstallationRequest {
    private UUID userId;
    private UUID serverId;
    /** Base64 of the X.509-encoded Ed25519 key the client registered with the hub. */
    private String publicKey;
    /** From {@code /api/auth/challenge}. */
    private String nonce;
    /** Base64 Ed25519 signature, see {@code AuthService#signedMessage}. */
    private String signature;
}
