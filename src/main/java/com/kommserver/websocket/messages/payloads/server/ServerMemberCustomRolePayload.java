package com.kommserver.websocket.messages.payloads.server;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ServerMemberCustomRolePayload {
    private UUID userId;
    private UUID serverId;
    private UUID roleId;
}
