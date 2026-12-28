package com.kommserver.websocket.messages.payloads.moderation;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class GetBansRequestPayload {
    private String correlationId;
    private UUID serverId;
    private UUID userId;
}
