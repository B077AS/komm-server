package com.kommserver.websocket.messages.payloads.moderation;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class UserKickedPayload {
    private UUID userId;
    private UUID kickedByUserId;
}
