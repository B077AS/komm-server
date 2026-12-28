package com.kommserver.service.chat;

import com.kommserver.model.db.Message;
import com.kommserver.model.dto.response.MessageSearchResponse;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Searches one channel's messages ({@code GET /api/channels/{id}/messages/search}). Every given
 * filter must match (AND); results are newest first, a page at a time, with the total count.
 *
 * <p>Text matching is a case-insensitive substring match per term ({@code ILIKE '%term%'}), served
 * by the trigram index from {@link MessageSearchIndexService}. Only text, code and poll (question)
 * messages are matched by text: a GIF's or image link's content is its URL.
 */
@Service
@RequiredArgsConstructor
public class MessageSearchService {

    public static final int MAX_PAGE_SIZE = 50;
    /** Deepest result reachable by paging; past this the search should be narrowed. */
    public static final int MAX_OFFSET = 10_000;
    private static final int MAX_TERMS = 10;
    private static final int MAX_TERM_LENGTH = 100;

    /** "quoted phrase" or a bare word; stray quotes in a word are dropped. */
    private static final Pattern TERM = Pattern.compile("\"([^\"]*)\"|(\\S+)");

    /** What a message must contain: an attachment of a kind, or a link. */
    public enum Has { FILE, IMAGE, VIDEO, AUDIO, LINK }

    /**
     * @param query   free text: words / "quoted phrases", each must appear; null/blank = no text filter
     * @param from    sender must be one of these; empty = anyone
     * @param mentions each of these users must be mentioned
     * @param before  sent strictly before (exclusive); null = no bound
     * @param after   sent at or after (inclusive); null = no bound
     */
    public record Criteria(String query, List<UUID> from, List<UUID> mentions, Set<Has> has,
                           Set<Message.MessageType> types, LocalDateTime before, LocalDateTime after) {
        public boolean isEmpty() {
            return terms(query).isEmpty() && from.isEmpty() && mentions.isEmpty() && has.isEmpty()
                    && types.isEmpty() && before == null && after == null;
        }
    }

    private final MessageService messageService;

    @PersistenceContext
    private EntityManager em;

    @Transactional(readOnly = true)
    /** @param oldestFirst order oldest → newest instead of the default newest → oldest */
    public MessageSearchResponse search(UUID channelId, Criteria c, int page, int pageSize,
                                        boolean oldestFirst, UUID viewerId) {
        Map<String, Object> params = new HashMap<>();
        String where = buildWhere(channelId, c, params);

        TypedQuery<Long> count = em.createQuery("select count(m)" + where, Long.class);
        params.forEach(count::setParameter);
        long total = count.getSingleResult();

        List<Message> found = List.of();
        if (total > (long) page * pageSize) {
            TypedQuery<Message> q = em.createQuery(
                    "select m" + where + (oldestFirst
                            ? " order by m.sentAt asc, m.messageId asc"
                            : " order by m.sentAt desc, m.messageId desc"), Message.class);
            params.forEach(q::setParameter);
            found = q.setFirstResult(page * pageSize).setMaxResults(pageSize).getResultList();
        }

        return MessageSearchResponse.builder()
                .total(total)
                .page(page)
                .pageSize(pageSize)
                .results(messageService.toPayloads(found, viewerId, false))
                .build();
    }

    /** {@code " from Message m where ..."} for {@code c}; fills {@code params}. Values are always bound, never inlined. */
    static String buildWhere(UUID channelId, Criteria c, Map<String, Object> params) {
        StringBuilder w = new StringBuilder(" from Message m where m.channelId = :channelId");
        params.put("channelId", channelId);

        List<String> terms = terms(c.query());
        if (!terms.isEmpty()) {
            w.append(" and m.messageType in (:textTypes)");
            params.put("textTypes", List.of(Message.MessageType.TEXT, Message.MessageType.CODE, Message.MessageType.POLL));
            for (int i = 0; i < terms.size(); i++) {
                w.append(" and m.content ilike :t").append(i).append(" escape '!'");
                params.put("t" + i, "%" + escapeLike(terms.get(i)) + "%");
            }
        }
        if (!c.from().isEmpty()) {
            w.append(" and m.senderId in (:from)");
            params.put("from", c.from());
        }
        for (int i = 0; i < c.mentions().size(); i++) {
            // the mention wire format inside content: <@uuid>
            w.append(" and m.content like :m").append(i);
            params.put("m" + i, "%<@" + c.mentions().get(i) + ">%");
        }
        if (!c.types().isEmpty()) {
            w.append(" and m.messageType in (:types)");
            params.put("types", c.types());
        }
        for (Has h : c.has()) {
            switch (h) {
                case FILE -> w.append(" and m.hasAttachments = true");
                case IMAGE -> {
                    w.append(" and (m.messageType = :urlImage or ").append(attachmentOfType("image")).append(")");
                    params.put("urlImage", Message.MessageType.URL_IMAGE);
                }
                case VIDEO -> w.append(" and ").append(attachmentOfType("video"));
                case AUDIO -> w.append(" and ").append(attachmentOfType("audio"));
                case LINK -> {
                    // GIF / image-link messages are URLs by nature; a "link" is one written in text
                    w.append(" and m.messageType = :linkType"
                            + " and (m.content ilike '%http://%' or m.content ilike '%https://%')");
                    params.put("linkType", Message.MessageType.TEXT);
                }
            }
        }
        if (c.before() != null) {
            w.append(" and m.sentAt < :before");
            params.put("before", c.before());
        }
        if (c.after() != null) {
            w.append(" and m.sentAt >= :after");
            params.put("after", c.after());
        }
        return w.toString();
    }

    private static String attachmentOfType(String major) {
        // major is one of three constants above, never user input
        return "exists (select 1 from MessageAttachment a where a.messageId = m.messageId"
                + " and lower(a.fileType) like '" + major + "/%')";
    }

    /** The search terms in {@code query}: "quoted phrases" and words, at most {@value #MAX_TERMS}. */
    static List<String> terms(String query) {
        if (query == null || query.isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        Matcher m = TERM.matcher(query);
        while (m.find() && out.size() < MAX_TERMS) {
            String t = m.group(1) != null ? m.group(1).strip() : m.group(2).replace("\"", "");
            if (t.isEmpty()) continue;
            if (t.length() > MAX_TERM_LENGTH) t = t.substring(0, MAX_TERM_LENGTH);
            out.add(t);
        }
        return out;
    }

    /** Makes {@code %}, {@code _} and the escape char itself literal for {@code LIKE ... ESCAPE '!'}. */
    static String escapeLike(String s) {
        return s.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
