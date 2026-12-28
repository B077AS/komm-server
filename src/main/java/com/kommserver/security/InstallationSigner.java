package com.kommserver.security;

import com.kommserver.config.DataDir;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.Signature;
import java.util.Base64;
import java.util.UUID;

/** Proves to the hub that this is the installation it issued a certificate to, by signing its challenge. */
@Component
public class InstallationSigner {

    @Value("${jwt.keys.directory}")
    private String keysDirectory;

    @Value("${jwt.keys.private}")
    private String privateKeyFile;

    @Value("${jwt.keys.public}")
    private String publicKeyFile;

    private KeyPair keyPair;

    // The key pair is shared with the activation that runs before Spring starts (PreBootActivation), which
    // generates it on a first start so that the CSR it sends to the hub is signed by the very same key.
    @PostConstruct
    public void init() {
        try {
            keyPair = InstallationKeys.loadOrGenerate(
                    DataDir.resolve(keysDirectory), DataDir.resolve(privateKeyFile), DataDir.resolve(publicKeyFile));
        } catch (Exception e) {
            throw new RuntimeException("Failed to load or generate installation key pair", e);
        }
    }

    /** Base64 signature over the hub's nonce. The hub builds the same text, see its handshake interceptor. */
    public String signHubChallenge(UUID installationId, String nonce) throws GeneralSecurityException {
        Signature signature = Signature.getInstance("SHA384withECDSA");
        signature.initSign(keyPair.getPrivate());
        signature.update(String.join("\n", "komm-server-auth-v1", installationId.toString(), nonce)
                .getBytes(StandardCharsets.UTF_8));
        return Base64.getEncoder().encodeToString(signature.sign());
    }
}
