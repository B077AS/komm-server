package com.kommserver.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;

/** The nonces clients sign to log in. Each one works once. */
@Component
public class LoginChallenges {

    private final SecureRandom random = new SecureRandom();

    private final Cache<String, Boolean> open = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofMinutes(2))
            .build();

    public String create() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        open.put(nonce, Boolean.TRUE);
        return nonce;
    }

    public boolean consume(String nonce) {
        return nonce != null && open.asMap().remove(nonce) != null;
    }
}
