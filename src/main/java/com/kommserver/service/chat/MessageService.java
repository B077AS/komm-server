package com.kommserver.service.chat;

import com.kommserver.service.member.PermissionService;
import com.kommserver.websocket.managers.WebrtcRoomsManager;
import java.io.InputStream;
import org.springframework.core.io.FileSystemResource;
import org.springframework.web.multipart.MultipartFile;
import com.kommserver.config.DataDir;
import com.kommserver.model.db.ChannelRead;
import com.kommserver.model.db.Message;
import com.kommserver.model.db.MessageAttachment;
import com.kommserver.model.db.PendingChannelAttachment;
import com.kommserver.model.dto.response.AttachmentUploadResponse;
import com.kommserver.model.dto.response.ErrorResponse;
import com.kommserver.model.dto.response.MessageWindowResponse;
import com.kommserver.repository.ChannelReadRepository;
import com.kommserver.repository.MessageAttachmentRepository;
import com.kommserver.repository.MessageReactionRepository;
import com.kommserver.repository.MessageRepository;
import com.kommserver.repository.PendingChannelAttachmentRepository;
import com.kommserver.websocket.messages.payloads.chat.ChannelMessageReactionAdd;
import com.kommserver.websocket.messages.payloads.chat.MessageReceivedPayload;
import com.kommserver.websocket.messages.payloads.chat.MessageSentPayload;
import com.kommserver.websocket.messages.payloads.chat.PollSummary;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import org.apache.commons.io.FilenameUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class MessageService {

    private final MessageRepository messageRepository;
    private final MessageAttachmentRepository messageAttachmentRepository;
    private final MessageReactionRepository messageReactionRepository;
    private final PendingChannelAttachmentRepository pendingAttachmentRepository;
    private final ChannelReadRepository channelReadRepository;
    private final PollService pollService;
    private final PermissionService permissionService;
    private final WebrtcRoomsManager webrtcRoomsManager;

    @Value("${komm.attachments.base-path}")
    private String attachmentsBasePath;

    public AttachmentUploadResponse uploadChannelAttachment(UUID channelId, UUID uploaderId,
                                                            MultipartFile file, String originalFileName,
                                                            String contentType) throws IOException {
        String safeFileName = sanitizeFileName(originalFileName);
        String extension = FilenameUtils.getExtension(originalFileName);
        String diskFileName = UUID.randomUUID() + (extension.isBlank() ? "" : "." + extension);

        // Stored relative to the data folder (as it always was), so the folder can move.
        Path filePath = Paths.get(attachmentsBasePath, channelId.toString()).resolve(diskFileName);
        Path onDisk = DataDir.resolve(filePath);
        Files.createDirectories(onDisk.getParent());
        // Copied from the upload's temporary file: a 50 MB attachment never has to fit in memory.
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, onDisk);
        }

        PendingChannelAttachment saved = pendingAttachmentRepository.save(PendingChannelAttachment.builder()
                .channelId(channelId)
                .uploaderId(uploaderId)
                .filePath(filePath.toString())
                .fileName(safeFileName)
                .fileSize(file.getSize())
                .fileType(contentType != null ? contentType : "application/octet-stream")
                .uploadedAt(LocalDateTime.now())
                .build());

        return AttachmentUploadResponse.builder().attachmentId(saved.getAttachmentId()).build();
    }

    public Optional<Message> findById(UUID messageId) {
        return messageRepository.findById(messageId);
    }

    /**
     * One contiguous slice of a channel's history, oldest → newest, for the client's
     * windowed message list. At most one of {@code beforeId} / {@code afterId} /
     * {@code aroundId} is set; none = the newest page. The anchor message itself is
     * included only for {@code around}. {@code viewerId} is the requesting user: poll
     * summaries carry their own choices. {@code inlineImages} as in {@link #toPayloads}.
     *
     * @return {@code null} if the anchor message does not exist in this channel
     */
    @Transactional(readOnly = true)
    public MessageWindowResponse getWindow(UUID channelId, UUID beforeId, UUID afterId, UUID aroundId,
                                           int limit, UUID viewerId, boolean inlineImages) {
        UUID anchorId = beforeId != null ? beforeId : afterId != null ? afterId : aroundId;
        Message anchor = null;
        if (anchorId != null) {
            anchor = messageRepository.findById(anchorId).orElse(null);
            if (anchor == null || !channelId.equals(anchor.getChannelId())) return null;
        }

        List<Message> older = List.of();   // newest-first
        List<Message> newer = List.of();   // oldest-first
        boolean hasOlder;
        boolean hasNewer;

        if (anchor == null) {
            older = messageRepository.findLatestInChannel(channelId, PageRequest.of(0, limit + 1));
            hasOlder = older.size() > limit;
            if (hasOlder) older = older.subList(0, limit);
            hasNewer = false;
        } else if (beforeId != null) {
            older = messageRepository.findOlderInChannel(channelId, anchor.getSentAt(), anchor.getMessageId(),
                    PageRequest.of(0, limit + 1));
            hasOlder = older.size() > limit;
            if (hasOlder) older = older.subList(0, limit);
            hasNewer = true; // the anchor itself is newer
        } else if (afterId != null) {
            newer = messageRepository.findNewerInChannel(channelId, anchor.getSentAt(), anchor.getMessageId(),
                    PageRequest.of(0, limit + 1));
            hasNewer = newer.size() > limit;
            if (hasNewer) newer = newer.subList(0, limit);
            hasOlder = true; // the anchor itself is older
        } else {
            int olderCount = (limit - 1) / 2;
            int newerCount = limit - 1 - olderCount;
            older = messageRepository.findOlderInChannel(channelId, anchor.getSentAt(), anchor.getMessageId(),
                    PageRequest.of(0, olderCount + 1));
            hasOlder = older.size() > olderCount;
            if (hasOlder) older = older.subList(0, olderCount);
            newer = messageRepository.findNewerInChannel(channelId, anchor.getSentAt(), anchor.getMessageId(),
                    PageRequest.of(0, newerCount + 1));
            hasNewer = newer.size() > newerCount;
            if (hasNewer) newer = newer.subList(0, newerCount);
        }

        List<Message> ordered = new ArrayList<>(older.size() + newer.size() + 1);
        for (int i = older.size() - 1; i >= 0; i--) ordered.add(older.get(i));
        if (aroundId != null) ordered.add(anchor);
        ordered.addAll(newer);

        return MessageWindowResponse.builder()
                .messages(toPayloads(ordered, viewerId, inlineImages))
                .hasOlder(hasOlder)
                .hasNewer(hasNewer)
                .build();
    }

    /**
     * Payloads for {@code messages} in the same order, with reactions, attachments and polls batch-loaded.
     *
     * @param inlineImages put image attachments' bytes in {@code file64}, for clients that cannot fetch them;
     *                     {@code false} sends only the attachment's name/type/size
     */
    List<MessageReceivedPayload> toPayloads(List<Message> messages, UUID viewerId, boolean inlineImages) {
        if (messages.isEmpty()) return List.of();

        List<UUID> ids = messages.stream()
                .map(Message::getMessageId)
                .toList();

        // Load messages with their reactions
        Map<UUID, Message> withReactions = messageRepository.findByIdsWithReactions(ids)
                .stream()
                .collect(Collectors.toMap(Message::getMessageId, m -> m));

        // Load attachments for all messages in batch
        Map<UUID, List<MessageAttachment>> attachmentsByMessage = messageAttachmentRepository
                .findByMessageIdIn(ids)
                .stream()
                .collect(Collectors.groupingBy(MessageAttachment::getMessageId));

        List<UUID> pollIds = messages.stream()
                .filter(m -> m.getMessageType() == Message.MessageType.POLL)
                .map(Message::getMessageId)
                .toList();
        Map<UUID, PollSummary> polls = pollService.summaries(pollIds, viewerId);

        // The messages these reply to, and their attachments, in one query each
        Map<UUID, Message> repliedTo = messageRepository.findAllById(messages.stream()
                        .map(Message::getRepliedToId).filter(Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(Message::getMessageId, m -> m));
        List<UUID> repliedWithFiles = repliedTo.values().stream()
                .filter(m -> Boolean.TRUE.equals(m.getHasAttachments()))
                .map(Message::getMessageId).toList();
        Map<UUID, List<MessageAttachment>> repliedAttachments = repliedWithFiles.isEmpty() ? Map.of()
                : messageAttachmentRepository.findByMessageIdIn(repliedWithFiles).stream()
                .collect(Collectors.groupingBy(MessageAttachment::getMessageId));

        return messages.stream()
                .map(m -> {
                    MessageReceivedPayload p = toPayload(
                            withReactions.getOrDefault(m.getMessageId(), m),
                            attachmentsByMessage.getOrDefault(m.getMessageId(), Collections.emptyList()),
                            repliedTo.get(m.getRepliedToId()), repliedAttachments, inlineImages);
                    p.setPoll(polls.get(m.getMessageId()));
                    return p;
                })
                .toList();
    }

    public Message editMessage(UUID messageId, String newContent, String codeLanguage) {
        Message message = messageRepository.findById(messageId)
                .orElseThrow(() -> new java.util.NoSuchElementException("Message not found: " + messageId));
        message.setContent(newContent);
        message.setIsEdited(true);
        if (codeLanguage != null) {
            message.setCodeLanguage(codeLanguage);
        }
        return messageRepository.save(message);
    }

    public Message save(UUID userId, UUID serverId, MessageSentPayload sent) {
        return messageRepository.save(Message.builder()
                .senderId(userId)
                .serverId(serverId)
                .channelId(sent.getChannelId())
                .content(sent.getContent())
                .sentAt(LocalDateTime.now())
                .isEdited(false)
                .hasAttachments(sent.isHasAttachments())
                .repliedToId(sent.getRepliedToId())
                .messageType(sent.getMessageType())
                .codeLanguage(sent.getCodeLanguage())
                .build());
    }

    // ── Read state ────────────────────────────────────────────────────────────

    public Set<UUID> getUnreadChannelIds(UUID userId, Collection<UUID> channelIds) {
        if (channelIds.isEmpty()) return Collections.emptySet();

        List<Message> latestPerChannel = messageRepository.findLatestMessagePerChannel(List.copyOf(channelIds));

        Map<UUID, ChannelRead> readMap = channelReadRepository.findAllByUserId(userId)
                .stream().collect(Collectors.toMap(ChannelRead::getChannelId, r -> r));

        Set<UUID> unread = new HashSet<>();
        for (Message m : latestPerChannel) {
            if (m.getSenderId().equals(userId)) continue;
            ChannelRead read = readMap.get(m.getChannelId());
            if (read == null || m.getSentAt().isAfter(read.getLastReadAt())) {
                unread.add(m.getChannelId());
            }
        }
        return unread;
    }

    @Transactional
    public void markChannelRead(UUID userId, UUID channelId) {
        ChannelRead record = channelReadRepository.findByUserIdAndChannelId(userId, channelId)
                .orElse(ChannelRead.builder().userId(userId).channelId(channelId).build());
        record.setLastReadAt(LocalDateTime.now());
        channelReadRepository.save(record);
    }

    private MessageReceivedPayload toPayload(Message message, List<MessageAttachment> attachments,
                                             Message replied, Map<UUID, List<MessageAttachment>> repliedAttachments,
                                             boolean inlineImages) {
        MessageReceivedPayload.MessageReceivedPayloadBuilder builder = MessageReceivedPayload.builder()
                .messageId(message.getMessageId())
                .senderId(message.getSenderId())
                .channelId(message.getChannelId())
                .serverId(message.getServerId())
                .content(message.getContent())
                .sentAt(message.getSentAt())
                .edited(message.getIsEdited())
                .hasAttachments(message.getHasAttachments())
                .repliedToId(message.getRepliedToId())
                .messageType(message.getMessageType())
                .codeLanguage(message.getCodeLanguage());

        // Add reply info if present
        // Only from the same channel: a reply must not quote a message the reader may not be allowed to see.
        if (replied != null && replied.getChannelId().equals(message.getChannelId())) {
            builder.replyToSenderId(replied.getSenderId())
                    .replyToContent(replied.getContent())
                    .replyToMessageType(replied.getMessageType())
                    .replyToHasAttachments(Boolean.TRUE.equals(replied.getHasAttachments()));
            List<MessageAttachment> replyAtts = repliedAttachments.getOrDefault(replied.getMessageId(), List.of());
            if (!replyAtts.isEmpty()) {
                builder.replyToFileName(replyAtts.get(0).getFileName())
                        .replyToFileType(replyAtts.get(0).getFileType());
            }
        }

        // Add attachment info with base64 content ONLY for images
        if (message.getHasAttachments() && !attachments.isEmpty()) {
            MessageAttachment attachment = attachments.get(0); // Take first attachment

            builder.fileName(attachment.getFileName())
                    .fileType(attachment.getFileType())
                    .fileSize(attachment.getFileSize());

            // Only include base64 content for images
            if (inlineImages && isImageType(attachment.getFileType())) {
                String base64Content = readFileAsBase64(attachment.getFilePath());
                builder.file64(base64Content);

                if (base64Content == null) {
                    log.warn("Failed to load image attachment for message {}", message.getMessageId());
                }
            } else {
                builder.file64(null); // just the metadata
            }
        }

        // Add reactions
        List<ChannelMessageReactionAdd> reactions = message.getReactions() == null || message.getReactions().isEmpty()
                ? Collections.emptyList()
                : message.getReactions().stream()
                  .map(r -> ChannelMessageReactionAdd.builder()
                            .messageId(message.getMessageId())
                            .serverId(message.getServerId())
                            .channelId(message.getChannelId())
                            .userId(r.getId().getUserId())
                            .emoji(r.getId().getEmoji())
                            .build())
                  .collect(Collectors.toList());

        builder.reactions(reactions);

        return builder.build();
    }

    public ResponseEntity<?> getAttachmentResource(UUID messageId, UUID userId) {
        Message message = messageRepository.findById(messageId).orElse(null);
        if (message == null) {
            return ErrorResponse.of(HttpStatus.NOT_FOUND, "Message not found");
        }

        // Same rule as reading the channel: see it, or be connected to it (voice chat). The answer is the same as for
        // an unknown message, so ids cannot be probed.
        if (!permissionService.canView(userId, message.getServerId(), message.getChannelId())
                && !webrtcRoomsManager.isUserInChannel(message.getServerId(), message.getChannelId(), userId)) {
            log.warn("Attachment of messageId={} denied to userId={}", messageId, userId);
            return ErrorResponse.of(HttpStatus.NOT_FOUND, "Message not found");
        }
        if (!message.getHasAttachments()) {
            return ErrorResponse.of(HttpStatus.NOT_FOUND, "Message has no attachment");
        }

        List<MessageAttachment> attachments = messageAttachmentRepository.findByMessageIdIn(List.of(messageId));
        if (attachments.isEmpty()) {
            return ErrorResponse.of(HttpStatus.NOT_FOUND, "Attachment not found");
        }

        MessageAttachment attachment = attachments.get(0);
        Path filePath = DataDir.resolve(attachment.getFilePath());

        if (!Files.exists(filePath) || !Files.isReadable(filePath)) {
            log.error("Attachment file missing or unreadable: {}", filePath);
            return ErrorResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "Attachment file unavailable");
        }

        try {
            String mime = attachment.getFileType() != null ? attachment.getFileType() : "application/octet-stream";

            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"" + attachment.getFileName() + "\"")
                    .contentType(MediaType.parseMediaType(mime))
                    .contentLength(Files.size(filePath))
                    .body(new FileSystemResource(filePath)); // streamed, not loaded into memory

        } catch (IOException e) {
            log.error("Failed to read attachment file for message {}", messageId, e);
            return ErrorResponse.of(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to read attachment");
        }
    }

    /**
     * Checks if the file type is an image.
     *
     * @param fileType MIME type of the file
     * @return true if it's an image type
     */
    private boolean isImageType(String fileType) {
        if (fileType == null) return false;
        return fileType.startsWith("image/");
    }

    @Transactional
    public void deleteAllInChannel(UUID channelId) {
        List<UUID> messageIds = messageRepository.findMessageIdsByChannelId(channelId);
        if (messageIds.isEmpty()) return;

        List<MessageAttachment> attachments = messageAttachmentRepository.findByMessageIdIn(messageIds);
        for (MessageAttachment att : attachments) {
            if (att.getFilePath() != null) {
                try {
                    Files.deleteIfExists(DataDir.resolve(att.getFilePath()));
                } catch (IOException e) {
                    log.warn("Could not delete attachment file {}: {}", att.getFilePath(), e.getMessage());
                }
            }
        }

        messageReactionRepository.deleteByMessageIdIn(messageIds);
        messageAttachmentRepository.deleteByMessageIdIn(messageIds);
        pollService.deleteForMessages(messageIds);
        messageRepository.deleteByChannelId(channelId);
        log.info("Deleted {} messages ({} attachments) for channelId={}", messageIds.size(), attachments.size(), channelId);
    }

    private static String sanitizeFileName(String name) {
        return name.replaceAll("[^a-zA-Z0-9._\\-]", "_");
    }

    private String readFileAsBase64(String storedFilePath) {
        try {
            Path filePath = DataDir.resolve(storedFilePath);
            if (Files.exists(filePath) && Files.isReadable(filePath)) {
                byte[] fileBytes = Files.readAllBytes(filePath);
                return Base64.getEncoder().encodeToString(fileBytes);
            } else {
                log.error("File not found or not readable: {}", filePath);
                return null;
            }
        } catch (IOException e) {
            log.error("Failed to read attachment file at path {}", storedFilePath, e);
            return null;
        }
    }
}