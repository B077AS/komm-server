package com.kommserver.controller;

import com.kommserver.security.LoginChallenges;
import java.util.Map;
import com.kommserver.model.dto.request.LoginInstallationRequest;
import com.kommserver.model.dto.response.AuthResponse;
import com.kommserver.service.auth.AuthService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final LoginChallenges challenges;

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(@RequestBody LoginInstallationRequest request) {
        return ResponseEntity.ok(authService.login(request));
    }

    /** A nonce for the client to sign, see {@link AuthService#login}. */
    @PostMapping("/challenge")
    public ResponseEntity<Map<String, String>> challenge() {
        return ResponseEntity.ok(Map.of("nonce", challenges.create()));
    }
}
