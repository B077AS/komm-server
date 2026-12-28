package com.kommserver.security;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.InetAddress;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Limits how often one address can call the login endpoints, so that nobody can flood out the nonces other people are
 * about to sign. A sign-in takes two requests; the limit leaves room for a whole household reconnecting at once.
 */
@Component
public class LoginRateLimitFilter extends OncePerRequestFilter {

    private static final int REQUESTS_PER_MINUTE = 120;

    /** Requests of one address in the minute that started with its first one. */
    private final Cache<String, AtomicInteger> counts = Caffeine.newBuilder()
            .maximumSize(10_000)
            .expireAfterWrite(Duration.ofMinutes(1))
            .build();

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/auth/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        AtomicInteger count = counts.get(clientKey(request.getRemoteAddr()), key -> new AtomicInteger());
        if (count.incrementAndGet() > REQUESTS_PER_MINUTE) {
            response.setStatus(429);
            response.setHeader("Retry-After", "60");
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"Too Many Requests\",\"message\":\"Too many sign-in attempts\"}");
            return;
        }
        chain.doFilter(request, response);
    }

    /** IPv4 by address; IPv6 by its /64, which is what one connection is usually given. */
    static String clientKey(String address) {
        if (address.indexOf(':') < 0) return address;
        try {
            return Arrays.toString(Arrays.copyOf(InetAddress.getByName(address).getAddress(), 8));
        } catch (IOException e) {
            return address;
        }
    }
}
