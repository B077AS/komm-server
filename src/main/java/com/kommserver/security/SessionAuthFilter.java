package com.kommserver.security;

import java.util.Optional;
import com.google.gson.Gson;
import com.kommserver.model.dto.response.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Map;

@Component
@RequiredArgsConstructor
public class SessionAuthFilter extends OncePerRequestFilter {

    private final Gson gson;
    private final SessionStore sessionStore;

    /**
     * The login endpoints are public. Spring Boot also runs this bean outside the security chains, so it
     * steps aside here.
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith(request.getContextPath() + "/api/auth/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain)
            throws ServletException, IOException {

        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            filterChain.doFilter(request, response);
            return;
        }

        Optional<SessionStore.Session> session = sessionStore.find(header.substring(7));
        if (session.isEmpty()) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json");

            // The client looks for "expired" to know that logging in again will help
            ErrorResponse errorResponse = ErrorResponse.builder()
                    .message("Session expired. Please login again.")
                    .error("TOKEN_EXPIRED")
                    .status(401)
                    .build();

            response.getWriter().write(gson.toJson(errorResponse));
            return; // answered: the request must not reach the controllers
        }

        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                session.get().userId(),   // principal is a UUID
                null,
                List.of(new SimpleGrantedAuthority("ROLE_USER"))
        );
        auth.setDetails(Map.of("serverId", session.get().serverId()));
        SecurityContextHolder.getContext().setAuthentication(auth);

        filterChain.doFilter(request, response);
    }
}