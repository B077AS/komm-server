package com.kommserver.service.server;

import com.kommserver.bot.BotService;
import com.kommserver.service.channel.ChannelService;
import com.kommserver.service.chat.MessageService;
import com.kommserver.service.member.PermissionService;
import com.kommserver.model.dto.response.ServerOverviewResponse;
import com.kommserver.model.dto.summary.ChannelSummary;
import com.kommserver.model.dto.summary.ChannelSummary.ChannelType;
import com.kommserver.websocket.managers.WebrtcRoomsManager;
import com.kommserver.websocket.messages.UserSessionEntry;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Builds the answer a client opens a server with. */
@Service
@RequiredArgsConstructor
public class ServerOverviewService {

    private final ChannelService channelService;
    private final MessageService messageService;
    private final PermissionService permissionService;
    private final BotService botService;
    private final WebrtcRoomsManager webrtcRoomsManager;

    public ServerOverviewResponse getOverview(UUID serverId, UUID userId) {
        Map<UUID, ChannelSummary> channels = visibleChannels(serverId, userId);

        // A member can be moved into a voice channel they can't see: they still need its overrides.
        Set<UUID> permissionChannels = new HashSet<>(channels.keySet());
        WebrtcRoomsManager.ChannelRef room = webrtcRoomsManager.getCurrentRoomInServer(serverId, userId);
        if (room != null) permissionChannels.add(room.channelId());

        Map<UUID, List<UserSessionEntry>> voiceUsers = new HashMap<>();
        channels.forEach((channelId, channel) -> {
            if (channel.getChannelType() != ChannelType.VOICE) return;
            List<UserSessionEntry> users = List.copyOf(webrtcRoomsManager.getEntriesInChannel(serverId, channelId));
            if (!users.isEmpty()) voiceUsers.put(channelId, users);
        });

        return ServerOverviewResponse.builder()
                .permissions(permissionService.getServerPermissions(serverId, userId))
                .channels(channels)
                .channelPermissions(permissionService.getChannelOverrides(permissionChannels))
                .voiceUsers(voiceUsers)
                .bots(botService.getServerBots(serverId))
                .build();
    }

    private Map<UUID, ChannelSummary> visibleChannels(UUID serverId, UUID userId) {
        Map<UUID, ChannelSummary> visible = new HashMap<>();
        channelService.getServerChannels(serverId).forEach((channelId, channel) -> {
            ChannelType t = channel.getChannelType();
            boolean isDecoration = t == ChannelType.SPACER || t == ChannelType.DIVIDER || t == ChannelType.TITLE;
            if (isDecoration || permissionService.canView(userId, serverId, channelId)) visible.put(channelId, channel);
        });
        messageService.getUnreadChannelIds(userId, visible.keySet())
                .forEach(channelId -> visible.get(channelId).setHasUnread(true));
        return visible;
    }
}
