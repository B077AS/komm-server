package com.kommserver.websocket.messages.payloads.auth;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class UserSignedOutPayload {
    private UUID userId;
    /** The key of the one device signed out, null when all of them are. */
    private String publicKey;
}
