package com.kommserver.model.dto.response;

import com.kommserver.websocket.messages.payloads.chat.MessageReceivedPayload;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * A contiguous slice of a channel's history ({@code GET /api/channels/{id}/messages}).
 * {@code messages} is ordered oldest → newest; the flags say whether the channel has
 * more messages beyond either end of the slice.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MessageWindowResponse {
    private List<MessageReceivedPayload> messages;
    private boolean hasOlder;
    private boolean hasNewer;
}
