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
public class BanUserNotificationPayload {
    private UUID serverId;
    private UUID targetUserId;
    private UUID requesterId;
    private String reason;
}
