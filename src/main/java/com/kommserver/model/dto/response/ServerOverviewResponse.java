package com.kommserver.model.dto.response;

import com.kommserver.model.dto.summary.BotSummary;
import com.kommserver.model.dto.summary.ChannelSummary;
import com.kommserver.model.dto.summary.ServerPermissionsSummary;
import com.kommserver.websocket.messages.UserSessionEntry;
import com.kommserver.websocket.messages.payloads.permission.ChannelPermissionsUpdatedPayload;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Everything a client needs to show the server, in one answer: it used to take a request or two per channel. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ServerOverviewResponse {
    private ServerPermissionsSummary permissions;
    /** The channels the caller can see, with their unread state. */
    private Map<UUID, ChannelSummary> channels;
    /** Role overrides of those channels, and of the one the caller is connected to. Channels without any are left out. */
    private List<ChannelPermissionsUpdatedPayload> channelPermissions;
    /** Who is connected to each visible voice channel. Empty channels are left out. */
    private Map<UUID, List<UserSessionEntry>> voiceUsers;
    private List<BotSummary> bots;
}
