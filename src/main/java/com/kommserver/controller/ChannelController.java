package com.kommserver.controller;

import com.google.gson.Gson;
import com.kommserver.model.db.Permission;
import com.kommserver.model.db.Channel.ChannelType;
import com.kommserver.model.dto.request.ChannelCreateRequest;
import com.kommserver.model.dto.request.ChannelUpdateRequest;
import com.kommserver.model.dto.response.ErrorResponse;
import com.kommserver.model.dto.summary.ChannelSummary;
import com.kommserver.security.SecurityUtil;
import com.kommserver.service.ChannelService;
import com.kommserver.model.db.Message;
import com.kommserver.service.MessageSearchService;
import com.kommserver.service.MessageService;
import com.kommserver.service.PermissionService;
import com.kommserver.sfu.LiveKitTokenService;
import com.kommserver.websocket.senders.ClientMessageSender;
import com.kommserver.websocket.managers.WebrtcRoomsManager;
import com.kommserver.websocket.messages.UserSessionEntry;
import com.kommserver.websocket.messages.WsMessage;
import com.kommserver.websocket.messages.WsMessageType;
import com.kommserver.websocket.messages.payloads.ChannelCreatedPayload;
import com.kommserver.websocket.messages.payloads.ChannelUpdatedPayload;
import com.kommserver.websocket.messages.payloads.ChannelDeletedPayload;
import com.kommserver.websocket.messages.payloads.ChannelsReorderedPayload;
import com.kommserver.websocket.messages.payloads.StreamEndedPayload;
import com.kommserver.websocket.messages.payloads.StreamViewerCountPayload;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/channels")
public class ChannelController {

    private final SecurityUtil securityUtil;
    private final ChannelService channelService;
    private final MessageService messageService;
    private final MessageSearchService messageSearchService;
    private final WebrtcRoomsManager webrtcRoomsManager;
    private final LiveKitTokenService liveKitTokenService;
    private final ClientMessageSender clientMessageSender;
    private final PermissionService permissionService;
    private final Gson gson;

    private static boolean containsEmoji(String text) {
        return text.codePoints().anyMatch(cp ->
                cp > 0xFFFF
                || Character.getType(cp) == Character.OTHER_SYMBOL
                || (cp >= 0x2300 && cp <= 0x23FF)
                || (cp >= 0x2600 && cp <= 0x27BF)
                || (cp >= 0xFE00 && cp <= 0xFE0F)
                || (cp >= 0x1F000 && cp <= 0x1FFFF));
    }

    @GetMapping("/list")
    public ResponseEntity<?> getServerChannels() {
        try {
            UUID serverId = securityUtil.getCurrentServerId();
            UUID userId = securityUtil.getCurrentUserId();
            Map<UUID, ChannelSummary> all = channelService.getServerChannels(serverId);
            Map<UUID, ChannelSummary> visible = all.entrySet().stream()
                    .filter(e -> {
                        ChannelSummary.ChannelType t = e.getValue().getChannelType();
                        boolean isDecoration = t == ChannelSummary.ChannelType.SPACER
                                || t == ChannelSummary.ChannelType.DIVIDER
                                || t == ChannelSummary.ChannelType.TITLE;
                        return isDecoration || permissionService.canView(userId, serverId, e.getKey());
                    })
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

            Set<UUID> unreadChannelIds = messageService.getUnreadChannelIds(userId, visible.keySet());
            unreadChannelIds.forEach(id -> {
                ChannelSummary c = visible.get(id);
                if (c != null) c.setHasUnread(true);
            });

            return ResponseEntity.ok(visible);
        } catch (Exception e) {
            log.error("Failed to retrieve channels: {}", e.getMessage(), e);
            return ErrorResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "Error: " + e.getMessage());
        }
    }

    /** Whether the caller can see this channel of their server, or is connected to it (a member moved into a hidden one). */
    private boolean canUse(UUID channelId) {
        UUID serverId = securityUtil.getCurrentServerId();
        UUID userId = securityUtil.getCurrentUserId();
        return channelService.getChannelById(serverId, channelId).isPresent()
                && (permissionService.canView(userId, serverId, channelId)
                || webrtcRoomsManager.isUserInChannel(serverId, channelId, userId));
    }

    @PutMapping("/{channelId}/read")
    public ResponseEntity<?> markChannelRead(@PathVariable UUID channelId) {
        try {
            UUID userId = securityUtil.getCurrentUserId();
            if (!canUse(channelId)) return ErrorResponse.of(HttpStatus.NOT_FOUND, "Channel not found");
            messageService.markChannelRead(userId, channelId);
            return ResponseEntity.noContent().build();
        } catch (Exception e) {
            log.error("Failed to mark channel {} as read: {}", channelId, e.getMessage(), e);
            return ErrorResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "Error: " + e.getMessage());
        }
    }

    @GetMapping("/{channelId}/users")
    public ResponseEntity<?> getConnectedUsers(@PathVariable UUID channelId) {
        try {
            UUID serverId = securityUtil.getCurrentServerId();
            if (!canUse(channelId)) return ErrorResponse.of(HttpStatus.NOT_FOUND, "Channel not found");
            Collection<UserSessionEntry> userIds = webrtcRoomsManager.getEntriesInChannel(serverId, channelId);
            return ResponseEntity.ok(userIds);
        } catch (Exception e) {
            log.error("Failed to retrieve connected users: {}", e.getMessage(), e);
            return ErrorResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "Error: " + e.getMessage());
        }
    }

    /** Ids of every server member who can view the channel; feeds the client's @mention suggestions. */
    @GetMapping("/{channelId}/viewers")
    public ResponseEntity<?> getChannelViewers(@PathVariable UUID channelId) {
        try {
            UUID serverId = securityUtil.getCurrentServerId();
            UUID userId = securityUtil.getCurrentUserId();
            if (channelService.getChannelById(serverId, channelId).isEmpty()) {
                return ErrorResponse.of(HttpStatus.NOT_FOUND, "Channel not found");
            }
            if (!permissionService.hasInChannel(userId, serverId, channelId, Permission.VIEW_CHANNEL)) {
                return ErrorResponse.of(HttpStatus.FORBIDDEN, "Missing permission: VIEW_CHANNEL");
            }
            return ResponseEntity.ok(permissionService.getChannelViewerIds(serverId, channelId));
        } catch (Exception e) {
            log.error("Failed to retrieve viewers of channel {}: {}", channelId, e.getMessage(), e);
            return ErrorResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "Error: " + e.getMessage());
        }
    }

    /**
     * A slice of the channel's history, oldest → newest, with {@code hasOlder} / {@code hasNewer}.
     * At most one of {@code before} / {@code after} / {@code around} (message ids); none = the newest page.
     * {@code around} includes the message itself, roughly centred in the slice.
     * {@code images=fetch}: the client downloads pictures itself; otherwise they are inside the answer.
     */
    @GetMapping("/{channelId}/messages")
    public ResponseEntity<?> getMessageWindow(@PathVariable UUID channelId,
                                              @RequestParam(required = false) UUID before,
                                              @RequestParam(required = false) UUID after,
                                              @RequestParam(required = false) UUID around,
                                              @RequestParam(defaultValue = "50") int limit,
                                              @RequestParam(defaultValue = "inline") String images) {
        try {
            UUID serverId = securityUtil.getCurrentServerId();
            UUID userId = securityUtil.getCurrentUserId();
            if (userId == null) {
                return ErrorResponse.of(HttpStatus.UNAUTHORIZED, "Not authenticated");
            }
            int anchors = (before != null ? 1 : 0) + (after != null ? 1 : 0) + (around != null ? 1 : 0);
            if (anchors > 1) {
                return ErrorResponse.of(HttpStatus.BAD_REQUEST, "Use only one of before, after, around");
            }
            if (channelService.getChannelById(serverId, channelId).isEmpty()) {
                return ErrorResponse.of(HttpStatus.NOT_FOUND, "Channel not found");
            }
            if (!permissionService.hasInChannel(userId, serverId, channelId, Permission.VIEW_CHANNEL)) {
                return ErrorResponse.of(HttpStatus.FORBIDDEN, "Missing permission: VIEW_CHANNEL");
            }
            limit = Math.clamp(limit, 1, 100);
            var window = messageService.getWindow(channelId, before, after, around, limit, userId,
                    !"fetch".equals(images));
            if (window == null) {
                return ErrorResponse.of(HttpStatus.NOT_FOUND, "Message not found in this channel");
            }
            return ResponseEntity.ok(window);
        } catch (Exception e) {
            log.error("Failed to retrieve message window for channel {}: {}", channelId, e.getMessage(), e);
            return ErrorResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "Error: " + e.getMessage());
        }
    }

    /**
     * Searches the channel's messages, newest first, {@code limit} per page (0-based {@code page}).
     * Every given filter must match:
     * <ul>
     *   <li>{@code q} — words and "quoted phrases", each a case-insensitive substring of the text</li>
     *   <li>{@code from} / {@code mentions} — user ids (repeat the parameter or comma-separate)</li>
     *   <li>{@code has} — file, image, video, audio, link</li>
     *   <li>{@code type} — text, code, gif, poll, url_image</li>
     *   <li>{@code before} (exclusive) / {@code after} (inclusive) — ISO date-time, or a date = its start</li>
     * </ul>
     * {@code sort} = newest (default) or oldest.
     */
    @GetMapping("/{channelId}/messages/search")
    public ResponseEntity<?> searchMessages(@PathVariable UUID channelId,
                                            @RequestParam(required = false) String q,
                                            @RequestParam(required = false) List<UUID> from,
                                            @RequestParam(required = false) List<UUID> mentions,
                                            @RequestParam(required = false) List<String> has,
                                            @RequestParam(required = false) List<String> type,
                                            @RequestParam(required = false) String before,
                                            @RequestParam(required = false) String after,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "25") int limit,
                                            @RequestParam(defaultValue = "newest") String sort) {
        try {
            UUID serverId = securityUtil.getCurrentServerId();
            UUID userId = securityUtil.getCurrentUserId();
            if (userId == null) {
                return ErrorResponse.of(HttpStatus.UNAUTHORIZED, "Not authenticated");
            }
            if (channelService.getChannelById(serverId, channelId).isEmpty()) {
                return ErrorResponse.of(HttpStatus.NOT_FOUND, "Channel not found");
            }
            if (!permissionService.hasInChannel(userId, serverId, channelId, Permission.VIEW_CHANNEL)) {
                return ErrorResponse.of(HttpStatus.FORBIDDEN, "Missing permission: VIEW_CHANNEL");
            }

            MessageSearchService.Criteria criteria;
            try {
                criteria = new MessageSearchService.Criteria(
                        q,
                        from == null ? List.of() : List.copyOf(new LinkedHashSet<>(from)),
                        mentions == null ? List.of() : List.copyOf(new LinkedHashSet<>(mentions)),
                        parseEnums(has, MessageSearchService.Has.class, "has"),
                        parseEnums(type, Message.MessageType.class, "type"),
                        parseBound(before, "before"),
                        parseBound(after, "after"));
            } catch (IllegalArgumentException e) {
                return ErrorResponse.of(HttpStatus.BAD_REQUEST, e.getMessage());
            }
            if (criteria.isEmpty()) {
                return ErrorResponse.of(HttpStatus.BAD_REQUEST, "Empty search");
            }

            int pageSize = Math.clamp(limit, 1, MessageSearchService.MAX_PAGE_SIZE);
            if (page < 0 || (long) page * pageSize >= MessageSearchService.MAX_OFFSET) {
                return ErrorResponse.of(HttpStatus.BAD_REQUEST, "Page out of range; narrow the search");
            }
            String order = sort.toLowerCase(java.util.Locale.ROOT);
            if (!order.equals("newest") && !order.equals("oldest")) {
                return ErrorResponse.of(HttpStatus.BAD_REQUEST, "Unknown sort: " + sort);
            }
            boolean oldestFirst = order.equals("oldest");
            return ResponseEntity.ok(messageSearchService.search(channelId, criteria, page, pageSize, oldestFirst, userId));
        } catch (Exception e) {
            log.error("Failed to search messages in channel {}: {}", channelId, e.getMessage(), e);
            return ErrorResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "Error: " + e.getMessage());
        }
    }

    /** Comma-separated or repeated names, case-insensitive. */
    private static <E extends Enum<E>> Set<E> parseEnums(List<String> raw, Class<E> type, String param) {
        Set<E> out = EnumSet.noneOf(type);
        if (raw == null) return out;
        for (String part : raw) {
            for (String name : part.split(",")) {
                if (name.isBlank()) continue;
                try {
                    out.add(Enum.valueOf(type, name.strip().toUpperCase(java.util.Locale.ROOT)));
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("Unknown " + param + ": " + name.strip());
                }
            }
        }
        return out;
    }

    /** ISO date-time, or an ISO date meaning its start (00:00). */
    private static LocalDateTime parseBound(String raw, String param) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return raw.contains("T") ? LocalDateTime.parse(raw) : LocalDate.parse(raw).atStartOfDay();
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Invalid " + param + ": " + raw);
        }
    }

    @PutMapping("/reorder")
    public ResponseEntity<?> reorderChannels(@RequestBody List<UUID> channelIds) {
        try {
            UUID serverId = securityUtil.getCurrentServerId();
            UUID userId = securityUtil.getCurrentUserId();

            if (!permissionService.has(userId, serverId, Permission.EDIT_CHANNELS)) {
                return ErrorResponse.of(HttpStatus.FORBIDDEN, "Missing permission: EDIT_CHANNELS");
            }

            channelService.reorderChannels(serverId, channelIds);

            WsMessage msg = WsMessage.builder()
                    .type(WsMessageType.CHANNELS_REORDERED)
                    .payload(ChannelsReorderedPayload.builder().channelIds(channelIds).build())
                    .build();

            clientMessageSender.broadcastToServer(serverId, gson.toJson(msg));
            return ResponseEntity.ok().build();
        } catch (Exception e) {
            log.error("Failed to reorder channels: {}", e.getMessage(), e);
            return ErrorResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "Error: " + e.getMessage());
        }
    }

    @PostMapping
    public ResponseEntity<?> createChannel(@RequestBody ChannelCreateRequest request) {
        try {
            UUID serverId = securityUtil.getCurrentServerId();
            UUID userId = securityUtil.getCurrentUserId();

            if (serverId == null || userId == null) {
                return ErrorResponse.of(HttpStatus.UNAUTHORIZED, "Invalid session");
            }

            boolean nameRequired = request.getChannelType() == null
                    || (request.getChannelType() != ChannelType.SPACER
                        && request.getChannelType() != ChannelType.DIVIDER
                        && request.getChannelType() != ChannelType.CLOCK);
            if (nameRequired && (request.getChannelName() == null || request.getChannelName().isBlank())) {
                return ErrorResponse.of(HttpStatus.BAD_REQUEST, "Channel name is required");
            }
            if (nameRequired) {
                String cName = request.getChannelName().trim();
                if (cName.length() > 100) {
                    return ErrorResponse.of(HttpStatus.BAD_REQUEST, "Channel name must be 100 characters or fewer");
                }
                if (containsEmoji(cName)) {
                    return ErrorResponse.of(HttpStatus.BAD_REQUEST, "Channel name must not contain emoji");
                }
            }

            if (!permissionService.has(userId, serverId, Permission.CREATE_CHANNELS)) {
                log.warn("createChannel denied: userId={} on serverId={}", userId, serverId);
                return ErrorResponse.of(HttpStatus.FORBIDDEN, "Missing permission: CREATE_CHANNELS");
            }

            ChannelSummary created = channelService.createChannel(serverId, request);

            ChannelCreatedPayload payload = ChannelCreatedPayload.builder()
                    .channelId(created.getChannelId())
                    .serverId(created.getServerId())
                    .channelName(created.getChannelName())
                    .channelType(created.getChannelType())
                    .description(created.getDescription())
                    .position(created.getPosition())
                    .icon(created.getIcon())
                    .build();

            WsMessage msg = WsMessage.builder()
                    .type(WsMessageType.CHANNEL_CREATED)
                    .payload(payload)
                    .build();

            clientMessageSender.broadcastToServer(serverId, gson.toJson(msg));

            return ResponseEntity.ok(created);
        } catch (Exception e) {
            log.error("Failed to create channel: {}", e.getMessage(), e);
            return ErrorResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "Error: " + e.getMessage());
        }
    }

    @PutMapping("/{channelId}")
    public ResponseEntity<?> updateChannel(
            @PathVariable UUID channelId,
            @RequestBody ChannelUpdateRequest request) {
        if (request.getChannelName() != null && !request.getChannelName().isBlank()) {
            String cName = request.getChannelName().trim();
            if (cName.length() > 100) {
                return ErrorResponse.of(HttpStatus.BAD_REQUEST, "Channel name must be 100 characters or fewer");
            }
            if (containsEmoji(cName)) {
                return ErrorResponse.of(HttpStatus.BAD_REQUEST, "Channel name must not contain emoji");
            }
        }
        try {
            UUID serverId = securityUtil.getCurrentServerId();
            UUID userId = securityUtil.getCurrentUserId();

            if (!permissionService.has(userId, serverId, Permission.EDIT_CHANNELS)) {
                return ErrorResponse.of(HttpStatus.FORBIDDEN, "Missing permission: EDIT_CHANNELS");
            }

            ChannelSummary updated = channelService.updateChannel(serverId, channelId, request);

            WsMessage msg = WsMessage.builder()
                    .type(WsMessageType.CHANNEL_UPDATED)
                    .payload(ChannelUpdatedPayload.builder()
                            .channelId(updated.getChannelId())
                            .serverId(updated.getServerId())
                            .channelName(updated.getChannelName())
                            .icon(updated.getIcon())
                            .build())
                    .build();

            String json = gson.toJson(msg);
            clientMessageSender.broadcastToChannelViewers(serverId, channelId, json);
            // Members who were moved into a voice channel they cannot see have it on screen too.
            webrtcRoomsManager.getUsersInChannel(serverId, channelId).stream()
                    .filter(id -> !permissionService.canView(id, serverId, channelId))
                    .forEach(id -> clientMessageSender.sendToUser(serverId, id, json));
            return ResponseEntity.ok(updated);
        } catch (IllegalArgumentException e) {
            return ErrorResponse.of(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (Exception e) {
            log.error("Failed to update channel: {}", e.getMessage(), e);
            return ErrorResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "Error: " + e.getMessage());
        }
    }

    @DeleteMapping("/{channelId}")
    public ResponseEntity<?> deleteChannel(@PathVariable UUID channelId) {
        try {
            UUID serverId = securityUtil.getCurrentServerId();
            UUID userId = securityUtil.getCurrentUserId();

            if (!permissionService.has(userId, serverId, Permission.DELETE_CHANNELS)) {
                return ErrorResponse.of(HttpStatus.FORBIDDEN, "Missing permission: DELETE_CHANNELS");
            }

            if (channelService.getChannelById(serverId, channelId).isEmpty()) {
                return ErrorResponse.of(HttpStatus.NOT_FOUND, "Channel not found");
            }

            permissionService.deleteChannelPermissions(channelId);
            channelService.deleteChannel(channelId);

            // Immediately clean up voice state for the deleted channel so stale
            // registry entries and the LiveKit room don't linger if any clients
            // are offline or fail to send CHANNEL_LEAVE in response.
            Collection<UserSessionEntry> evicted = webrtcRoomsManager.evictChannel(serverId, channelId);
            liveKitTokenService.deleteRoom(serverId, channelId);

            // Notify other server members about stream state changes for any
            // users who were actively streaming or watching in the deleted channel.
            for (UserSessionEntry entry : evicted) {
                UUID evictedUserId = entry.getUserId();
                if (entry.isScreenSharingEnabled()) {
                    webrtcRoomsManager.clearWatchersForStreamer(evictedUserId);
                    String viewerCountMsg = gson.toJson(WsMessage.builder()
                            .type(WsMessageType.STREAM_VIEWER_COUNT)
                            .payload(StreamViewerCountPayload.builder()
                                    .streamerUserId(evictedUserId)
                                    .count(0)
                                    .build())
                            .build());
                    clientMessageSender.broadcastToServer(serverId, viewerCountMsg);
                    clientMessageSender.broadcastToServer(serverId, gson.toJson(WsMessage.builder()
                            .type(WsMessageType.STREAM_ENDED)
                            .payload(StreamEndedPayload.builder()
                                    .streamerUserId(evictedUserId)
                                    .build())
                            .build()));
                }
                webrtcRoomsManager.removeAsWatcher(evictedUserId).forEach((streamerId, count) ->
                        clientMessageSender.broadcastToServer(serverId, gson.toJson(WsMessage.builder()
                                .type(WsMessageType.STREAM_VIEWER_COUNT)
                                .payload(StreamViewerCountPayload.builder()
                                        .streamerUserId(streamerId)
                                        .count(count)
                                        .build())
                                .build())));
            }

            WsMessage msg = WsMessage.builder()
                    .type(WsMessageType.CHANNEL_DELETED)
                    .payload(ChannelDeletedPayload.builder()
                            .channelId(channelId)
                            .serverId(serverId)
                            .build())
                    .build();

            clientMessageSender.broadcastToServer(serverId, gson.toJson(msg));
            return ResponseEntity.noContent().build();
        } catch (Exception e) {
            log.error("Failed to delete channel: {}", e.getMessage(), e);
            return ErrorResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "Error: " + e.getMessage());
        }
    }
}
