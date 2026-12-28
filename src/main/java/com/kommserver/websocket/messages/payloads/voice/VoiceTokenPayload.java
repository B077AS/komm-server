package com.kommserver.websocket.messages.payloads.voice;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class VoiceTokenPayload {
    private String token;
    /**
     * The channel this token was issued for. Lets the client discard tokens from
     * superseded joins when the user rapidly clicks between several voice channels.
     */
    private UUID channelId;
}