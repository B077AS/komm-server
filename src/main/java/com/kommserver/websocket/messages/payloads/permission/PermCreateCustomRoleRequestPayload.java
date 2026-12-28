package com.kommserver.websocket.messages.payloads.permission;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import java.util.List;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PermCreateCustomRoleRequestPayload {
    private String correlationId;
    private UUID serverId;
    private UUID userId;
    private String roleName;
    private String color;
    private List<String> permissions;
}
