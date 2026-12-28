package com.kommserver.websocket.messages.payloads.auth;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class DeviceKeyCheckRequestPayload {
    private String correlationId;
    private UUID serverId;
    private UUID userId;
    private String publicKey;
}
