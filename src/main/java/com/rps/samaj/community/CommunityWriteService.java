package com.rps.samaj.community;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rps.samaj.api.dto.CommunityAndFeedDtos.CommentCreateRequest;
import com.rps.samaj.api.dto.CommunityAndFeedDtos.CommunityCommentDto;
import com.rps.samaj.api.dto.CommunityAndFeedDtos.CommunityPostCreateRequest;
import com.rps.samaj.api.dto.CommunityAndFeedDtos.CommunityPostDto;
import com.rps.samaj.api.dto.CommunityAndFeedDtos.CommunityPostMediaDto;
import com.rps.samaj.api.dto.CommunityAndFeedDtos.CommunityPostMediaIn;
import com.rps.samaj.api.dto.CommunityAndFeedDtos.CommunityPostTagDto;
import com.rps.samaj.config.cache.RedisCacheConfig;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Write path of the community feature. Each operation is one SQL statement (create-post with tags: two statements in
 * one transaction), counters are updated atomically in SQL, likes/saves are idempotent, and everything that is not
 * required to persist and return the result (notifications, push) runs asynchronously on a bounded executor.
 */
@Service
public class CommunityWriteService {

    static final int MAX_CONTENT = 10_000;
    static final int MAX_MEDIA = 10;
    static final int MAX_TAGS = 10;
    static final int MAX_TAG_LEN = 40;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectMapper objectMapper;
    private final CommunityFeedService feedService;
    private final CommunityAsyncTasks asyncTasks;
    private final CommunityRateLimiter rateLimiter;

    public CommunityWriteService(
            DataSource dataSource,
            PlatformTransactionManager txManager,
            ObjectMapper objectMapper,
            CommunityFeedService feedService,
            CommunityAsyncTasks asyncTasks,
            CommunityRateLimiter rateLimiter
    ) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.tx = new TransactionTemplate(txManager);
        this.objectMapper = objectMapper;
        this.feedService = feedService;
        this.asyncTasks = asyncTasks;
        this.rateLimiter = rateLimiter;
    }

    // ------------------------------------------------------------------ create post

    @CacheEvict(cacheNames = RedisCacheConfig.Names.COMMUNITY_POSTS, allEntries = true)
    public CommunityPostDto createPost(UUID authorId, CommunityPostCreateRequest body) {
        rateLimiter.check("post:" + authorId, 10, 60_000L);
        String content = body.content() == null ? "" : body.content().trim();
        if (content.isEmpty() && (body.media() == null || body.media().isEmpty())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Write something or add a photo");
        }
        if (content.length() > MAX_CONTENT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Post is too long (max " + MAX_CONTENT + " characters)");
        }
        String location = body.location() == null || body.location().isBlank() ? null : truncate(body.location().trim(), 255);

        List<CommunityPostMediaIn> mediaIn = body.media() == null ? List.of() : body.media();
        if (mediaIn.size() > MAX_MEDIA) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Too many attachments (max " + MAX_MEDIA + ")");
        }
        String[] mUrls = new String[mediaIn.size()];
        String[] mTypes = new String[mediaIn.size()];
        Integer[] mOrder = new Integer[mediaIn.size()];
        for (int i = 0; i < mediaIn.size(); i++) {
            CommunityPostMediaIn m = mediaIn.get(i);
            String url = m.url() == null ? "" : m.url().trim();
            if (url.isEmpty() || url.length() > 2000) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid attachment URL");
            }
            mUrls[i] = url;
            mTypes[i] = "VIDEO".equalsIgnoreCase(m.type() == null ? "" : m.type().trim()) ? "VIDEO" : "IMAGE";
            mOrder[i] = m.sortOrder() != null ? m.sortOrder() : i;
        }

        // Tags: unique by slug, capped, labels trimmed.
        Map<String, String> tagBySlug = new LinkedHashMap<>();
        if (body.tags() != null) {
            for (String raw : body.tags()) {
                if (raw == null) {
                    continue;
                }
                String label = raw.trim();
                while (label.startsWith("#")) {
                    label = label.substring(1).trim();
                }
                if (label.isEmpty()) {
                    continue;
                }
                label = truncate(label, MAX_TAG_LEN);
                tagBySlug.putIfAbsent(slugify(label), label);
                if (tagBySlug.size() >= MAX_TAGS) {
                    break;
                }
            }
        }
        String[] tagSlugs = tagBySlug.keySet().toArray(new String[0]);
        String[] tagNames = tagBySlug.values().toArray(new String[0]);

        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Timestamp nowTs = Timestamp.from(now);
        String emojiJson = writeJsonList(body.emojiCodes());
        String mentionJson = writeJsonList(body.mentionedUserIds());

        CreatedRow created = tagSlugs.length == 0
                ? insertPost(authorId, content, location, emojiJson, mentionJson, nowTs, mUrls, mTypes, mOrder, tagNames, tagSlugs)
                : tx.execute(st -> {
                    CreatedRow r = insertPost(authorId, content, location, emojiJson, mentionJson, nowTs, mUrls, mTypes, mOrder, tagNames, tagSlugs);
                    List<CommunityPostTagDto> tags = linkTags(r.id(), tagSlugs);
                    return new CreatedRow(r.id(), r.authorName(), r.authorAvatar(), r.media(), tags);
                });
        if (created == null) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not create post");
        }

        asyncTasks.afterPostCreated(created.id(), authorId, content);

        String iso = DateTimeFormatter.ISO_INSTANT.format(now);
        List<String> emoji = body.emojiCodes() == null ? List.of() : body.emojiCodes();
        List<String> mentions = body.mentionedUserIds() == null ? List.of() : body.mentionedUserIds();
        return new CommunityPostDto(
                created.id(),
                authorId.toString(),
                created.authorName(),
                created.authorAvatar(),
                content,
                location,
                emoji,
                mentions,
                created.tags(),
                created.media(),
                0, 0, 0, 0, 0,
                iso,
                iso,
                false,
                false
        );
    }

    private record CreatedRow(
            long id,
            String authorName,
            String authorAvatar,
            List<CommunityPostMediaDto> media,
            List<CommunityPostTagDto> tags
    ) {
    }

    private CreatedRow insertPost(
            UUID authorId, String content, String location, String emojiJson, String mentionJson, Timestamp nowTs,
            String[] mUrls, String[] mTypes, Integer[] mOrder, String[] tagNames, String[] tagSlugs
    ) {
        final String sql = """
                with np as (
                  insert into samaj_community_posts
                    (content, location, emoji_codes_json, mentioned_user_ids, like_count, comment_count, save_count,
                     share_count, view_count, created_at, updated_at, author_id)
                  values (?, ?, ?, ?, 0, 0, 0, 0, 0, ?, ?, ?)
                  returning id
                ),
                nm as (
                  insert into samaj_community_post_media (post_id, url, type, sort_order)
                  select np.id, u.url, u.type, u.so
                    from np cross join unnest(?::text[], ?::text[], ?::int[]) as u(url, type, so)
                  returning id, url, type, sort_order
                ),
                tg as (
                  insert into samaj_community_tags (name, slug)
                  select u.name, u.slug from unnest(?::text[], ?::text[]) as u(name, slug)
                  on conflict do nothing
                  returning id
                )
                select np.id, up.full_name, up.avatar_url, up.profile_key,
                       (select coalesce(json_agg(json_build_object('id', nm.id, 'url', nm.url, 'type', nm.type,
                                'sortOrder', coalesce(nm.sort_order, 0)) order by nm.sort_order, nm.id), '[]'::json)::text
                          from nm) as media_json
                  from np
                  left join samaj_user_profiles up on up.user_id = ?
                """;
        CreatedRow out = jdbc.execute((java.sql.Connection con) -> {
            Array aUrls = con.createArrayOf("text", mUrls);
            Array aTypes = con.createArrayOf("text", mTypes);
            Array aOrder = con.createArrayOf("int4", mOrder);
            Array aTagNames = con.createArrayOf("text", tagNames);
            Array aTagSlugs = con.createArrayOf("text", tagSlugs);
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                int i = 1;
                ps.setString(i++, content);
                ps.setString(i++, location);
                ps.setString(i++, emojiJson);
                ps.setString(i++, mentionJson);
                ps.setTimestamp(i++, nowTs);
                ps.setTimestamp(i++, nowTs);
                ps.setObject(i++, authorId);
                ps.setArray(i++, aUrls);
                ps.setArray(i++, aTypes);
                ps.setArray(i++, aOrder);
                ps.setArray(i++, aTagNames);
                ps.setArray(i++, aTagSlugs);
                ps.setObject(i, authorId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return null;
                    }
                    return new CreatedRow(
                            rs.getLong(1),
                            CommunityFeedService.displayName(rs.getString(2), rs.getString(4)),
                            rs.getString(3),
                            parseMedia(rs.getString(5)),
                            List.of()
                    );
                }
            }
        });
        if (out == null) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not create post");
        }
        return out;
    }

    private List<CommunityPostTagDto> linkTags(long postId, String[] slugs) {
        final String sql = """
                with ins as (
                  insert into samaj_post_tags (id, post_id, tag_id)
                  select md5(random()::text || clock_timestamp()::text || t.id::text)::uuid, ?, t.id
                    from samaj_community_tags t where t.slug = any(?::text[])
                  on conflict do nothing
                  returning tag_id
                )
                select t.id, t.name, t.slug from samaj_community_tags t join ins on ins.tag_id = t.id order by t.id
                """;
        List<CommunityPostTagDto> out = jdbc.execute((java.sql.Connection con) -> {
            Array a = con.createArrayOf("text", slugs);
            List<CommunityPostTagDto> tags = new ArrayList<>();
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setLong(1, postId);
                ps.setArray(2, a);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        tags.add(new CommunityPostTagDto(rs.getLong(1), rs.getString(2), rs.getString(3)));
                    }
                }
            }
            return tags;
        });
        return out == null ? List.of() : out;
    }

    // ------------------------------------------------------------------ like / save

    private enum Kind {
        LIKE("samaj_post_likes", "like_count"),
        SAVE("samaj_post_saves", "save_count");

        final String table;
        final String column;

        Kind(String table, String column) {
            this.table = table;
            this.column = column;
        }
    }

    /** {@code desired == null} toggles (legacy behaviour); otherwise the state is set idempotently. */
    @CacheEvict(cacheNames = RedisCacheConfig.Names.COMMUNITY_POSTS, allEntries = true)
    public CommunityPostDto react(UUID userId, long postId, boolean like, Boolean desired) {
        Kind k = like ? Kind.LIKE : Kind.SAVE;
        String sql;
        Object[] args;
        if (desired == null) {
            sql = "with del as (delete from " + k.table + " where post_id = ? and user_id = ? returning 1), "
                    + "ins as (insert into " + k.table + " (id, post_id, user_id) select ?, p.id, ? "
                    + "from samaj_community_posts p where p.id = ? and not exists "
                    + "(select 1 from " + k.table + " x where x.post_id = p.id and x.user_id = ?) "
                    + "on conflict do nothing returning 1) "
                    + "update samaj_community_posts set " + k.column + " = greatest(coalesce(" + k.column + ", 0) "
                    + "+ (select count(*) from ins)::int - (select count(*) from del)::int, 0) "
                    + "where id = ? returning " + k.column;
            args = new Object[]{postId, userId, UUID.randomUUID(), userId, postId, userId, postId};
        } else if (desired) {
            sql = "with ins as (insert into " + k.table + " (id, post_id, user_id) select ?, p.id, ? "
                    + "from samaj_community_posts p where p.id = ? on conflict do nothing returning 1) "
                    + "update samaj_community_posts set " + k.column + " = coalesce(" + k.column + ", 0) "
                    + "+ (select count(*) from ins)::int where id = ? returning " + k.column;
            args = new Object[]{UUID.randomUUID(), userId, postId, postId};
        } else {
            sql = "with del as (delete from " + k.table + " where post_id = ? and user_id = ? returning 1) "
                    + "update samaj_community_posts set " + k.column + " = greatest(coalesce(" + k.column + ", 0) "
                    + "- (select count(*) from del)::int, 0) where id = ? returning " + k.column;
            args = new Object[]{postId, userId, postId};
        }
        List<Integer> res = jdbc.query(sql, (rs, i) -> rs.getInt(1), args);
        if (res.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Post not found");
        }
        return feedService.getPost(postId, userId);
    }

    // ------------------------------------------------------------------ comments

    @CacheEvict(cacheNames = RedisCacheConfig.Names.COMMUNITY_POSTS, allEntries = true)
    public CommunityCommentDto addComment(UUID userId, long postId, CommentCreateRequest body) {
        rateLimiter.check("comment:" + userId, 30, 60_000L);
        String content = body.content() == null ? "" : body.content().trim();
        if (content.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Comment is required");
        }
        if (content.length() > 2000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Comment is too long (max 2000 characters)");
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        List<CommunityCommentDto> res = jdbc.query("""
                with c as (
                  insert into samaj_community_comments (post_id, author_id, content, created_at)
                  select p.id, ?, ?, ? from samaj_community_posts p where p.id = ?
                  returning id
                ),
                u as (
                  update samaj_community_posts set comment_count = coalesce(comment_count, 0) + 1
                   where id = ? and exists(select 1 from c)
                  returning id
                )
                select c.id, up.full_name, up.avatar_url, up.profile_key
                  from c left join samaj_user_profiles up on up.user_id = ?
                """, (rs, i) -> new CommunityCommentDto(
                rs.getLong(1),
                postId,
                userId.toString(),
                content,
                DateTimeFormatter.ISO_INSTANT.format(now),
                CommunityFeedService.displayName(rs.getString(2), rs.getString(4)),
                rs.getString(3)
        ), userId, content, Timestamp.from(now), postId, postId, userId);
        if (res.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Post not found");
        }
        return res.get(0);
    }

    @CacheEvict(cacheNames = RedisCacheConfig.Names.COMMUNITY_POSTS, allEntries = true)
    public void deleteComment(UUID userId, boolean admin, long postId, long commentId) {
        Long removed = jdbc.queryForObject("""
                with d as (
                  delete from samaj_community_comments
                   where id = ? and post_id = ? and (author_id = ? or ?)
                  returning post_id
                ),
                u as (
                  update samaj_community_posts set comment_count = greatest(coalesce(comment_count, 0) - 1, 0)
                   where id in (select post_id from d)
                  returning id
                )
                select count(*) from d
                """, Long.class, commentId, postId, userId, admin);
        if (removed != null && removed > 0) {
            return;
        }
        List<UUID> owner = jdbc.query("select author_id from samaj_community_comments where id = ? and post_id = ?",
                (rs, i) -> rs.getObject(1, UUID.class), commentId, postId);
        if (owner.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Comment not found");
        }
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Not your comment");
    }

    // ------------------------------------------------------------------ counters (fire and forget)

    public void trackView(long postId) {
        asyncTasks.bumpView(postId);
    }

    public void trackShare(long postId) {
        asyncTasks.bumpShare(postId);
    }

    // ------------------------------------------------------------------ helpers

    private List<CommunityPostMediaDto> parseMedia(String json) {
        List<CommunityPostMediaDto> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            for (JsonNode n : objectMapper.readTree(json)) {
                out.add(new CommunityPostMediaDto(n.path("id").asLong(), n.path("url").asText(""),
                        n.path("type").asText("IMAGE"), n.path("sortOrder").asInt(0)));
            }
        } catch (Exception ignored) {
            // the post is already saved; return it without media echo
        }
        return out;
    }

    private String writeJsonList(List<String> list) {
        try {
            return objectMapper.writeValueAsString(list == null ? List.of() : list);
        } catch (Exception e) {
            return "[]";
        }
    }

    private static String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    static String slugify(String raw) {
        String s = raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
        s = s.replaceAll("^-+", "").replaceAll("-+$", "");
        return s.isEmpty() ? "tag" : s;
    }
}
