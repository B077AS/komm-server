package com.kommserver.model.dto.response;

import com.kommserver.websocket.messages.payloads.chat.MessageReceivedPayload;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * One page of a channel message search ({@code GET /api/channels/{id}/messages/search}).
 * {@code results} is newest first; image attachments carry no inline bytes ({@code file64} is null).
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class MessageSearchResponse {
    /** Matching messages in the whole channel, not just this page. */
    private long total;
    /** 0-based. */
    private int page;
    private int pageSize;
    private List<MessageReceivedPayload> results;
}
