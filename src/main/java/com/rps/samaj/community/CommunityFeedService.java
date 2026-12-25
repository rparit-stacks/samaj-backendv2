package com.rps.samaj.community;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rps.samaj.api.dto.CommunityAndFeedDtos.CommunityCommentDto;
import com.rps.samaj.api.dto.CommunityAndFeedDtos.CommunityPostDto;
import com.rps.samaj.api.dto.CommunityAndFeedDtos.CommunityPostMediaDto;
import com.rps.samaj.api.dto.CommunityAndFeedDtos.CommunityPostTagDto;
import com.rps.samaj.api.dto.CommunityAndFeedDtos.FeedPageResponse;
import com.rps.samaj.api.dto.CommunityAndFeedDtos.PageResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

/**
 * Read path of the community feature. The database is in another data centre, so every statement costs a network
 * round trip: a feed page is ONE statement (post rows + author profile + media + tags + liked/saved-by-me folded in
 * with joins / correlated subselects). Legacy page/size requests add one count statement that runs in parallel.
 * Nothing here holds a transaction or loads entities.
 */
@Service
public class CommunityFeedService {

    public static final int MAX_PAGE_SIZE = 50;
    private static final UUID NIL_USER = new UUID(0L, 0L);
    private static final Timestamp FAR_FUTURE = Timestamp.from(Instant.parse("9999-12-31T00:00:00Z"));

    private static final String POST_SELECT = """
            select p.id, p.author_id, p.content, p.location, p.emoji_codes_json, p.mentioned_user_ids,
                   coalesce(p.like_count, 0), coalesce(p.comment_count, 0), coalesce(p.save_count, 0),
                   coalesce(p.share_count, 0), coalesce(p.view_count, 0), p.created_at, p.updated_at,
                   up.full_name, up.avatar_url, up.profile_key,
                   (select coalesce(json_agg(json_build_object('id', m.id, 'url', m.url, 'type', m.type,
                            'sortOrder', coalesce(m.sort_order, 0)) order by m.sort_order, m.id), '[]'::json)::text
                      from samaj_community_post_media m where m.post_id = p.id) as media_json,
                   (select coalesce(json_agg(json_build_object('id', t.id, 'name', t.name, 'slug', t.slug)
                            order by t.id), '[]'::json)::text
                      from samaj_post_tags l join samaj_community_tags t on t.id = l.tag_id
                     where l.post_id = p.id) as tags_json,
                   exists(select 1 from samaj_post_likes x where x.post_id = p.id and x.user_id = ?) as liked,
                   exists(select 1 from samaj_post_saves y where y.post_id = p.id and y.user_id = ?) as saved
              from samaj_community_posts p
              left join samaj_user_profiles up on up.user_id = p.author_id
            """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Executor readExecutor;

    public CommunityFeedService(
            DataSource dataSource,
            ObjectMapper objectMapper,
            @Qualifier("communityReadExecutor") Executor readExecutor
    ) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.objectMapper = objectMapper;
        this.readExecutor = readExecutor;
    }

    public FeedPageResponse<CommunityPostDto> list(
            int page,
            int size,
            String cursor,
            String tag,
            UUID authorId,
            Boolean savedOnly,
            UUID me
    ) {
        boolean saved = Boolean.TRUE.equals(savedOnly);
        if (saved && me == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Login required for saved posts");
        }
        int s = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        boolean keyset = cursor != null;
        int p = keyset ? 0 : Math.max(page, 0);

        StringBuilder filter = new StringBuilder("1 = 1");
        List<Object> filterArgs = new ArrayList<>();
        if (saved) {
            filter.append(" and exists(select 1 from samaj_post_saves sv where sv.post_id = p.id and sv.user_id = ?)");
            filterArgs.add(me);
        } else if (authorId != null) {
            filter.append(" and p.author_id = ?");
            filterArgs.add(authorId);
        } else if (tag != null && !tag.isBlank()) {
            filter.append(" and exists(select 1 from samaj_post_tags tl join samaj_community_tags tt on tt.id = tl.tag_id"
                    + " where tl.post_id = p.id and lower(tt.slug) = ?)");
            filterArgs.add(tag.trim().toLowerCase(Locale.ROOT));
        }

        Timestamp ts = FAR_FUTURE;
        long cid = Long.MAX_VALUE;
        if (keyset && !cursor.isBlank()) {
            long[] c = parseCursor(cursor);
            ts = Timestamp.from(Instant.ofEpochSecond(Math.floorDiv(c[0], 1_000_000L), Math.floorMod(c[0], 1_000_000L) * 1000L));
            cid = c[1];
        }

        UUID uid = me == null ? NIL_USER : me;
        List<Object> args = new ArrayList<>();
        args.add(uid);
        args.add(uid);
        args.addAll(filterArgs);
        args.add(ts);
        args.add(ts);
        args.add(cid);
        int limit = keyset ? s + 1 : s;
        long offset = keyset ? 0L : (long) p * s;
        args.add(limit);
        args.add(offset);

        String sql = POST_SELECT + " where " + filter
                + " and (p.created_at < ? or (p.created_at = ? and p.id < ?))"
                + " order by p.created_at desc, p.id desc limit ? offset ?";

        CompletableFuture<Long> countF = null;
        if (!keyset) {
            String countSql = "select count(*) from samaj_community_posts p where " + filter;
            Object[] countArgs = filterArgs.toArray();
            countF = CompletableFuture.supplyAsync(() -> jdbc.queryForObject(countSql, Long.class, countArgs), readExecutor);
        }

        List<PostRowDto> rows = jdbc.query(sql, (rs, i) -> mapPost(rs), args.toArray());

        boolean hasMore;
        long total;
        int totalPages;
        if (keyset) {
            hasMore = rows.size() > s;
            if (hasMore) {
                rows = new ArrayList<>(rows.subList(0, s));
            }
            total = -1;
            totalPages = -1;
        } else {
            try {
                total = countF.join() == null ? 0 : countF.join();
            } catch (CompletionException e) {
                throw e.getCause() instanceof RuntimeException re ? re : e;
            }
            totalPages = (int) ((total + s - 1) / s);
            hasMore = p + 1 < totalPages;
        }
        String next = null;
        if (hasMore && !rows.isEmpty()) {
            PostRowDto last = rows.get(rows.size() - 1);
            next = cursorOf(last.createdAtInstant(), last.dto().id());
        }
        List<CommunityPostDto> content = new ArrayList<>(rows.size());
        for (PostRowDto r : rows) {
            content.add(r.dto());
        }
        return new FeedPageResponse<>(content, total, totalPages, p, s, next, hasMore);
    }

    public CommunityPostDto getPost(long postId, UUID me) {
        UUID uid = me == null ? NIL_USER : me;
        List<PostRowDto> rows = jdbc.query(POST_SELECT + " where p.id = ?", (rs, i) -> mapPost(rs), uid, uid, postId);
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Post not found");
        }
        return rows.get(0).dto();
    }

    public PageResponse<CommunityCommentDto> listComments(long postId, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        List<Object[]> raw = new ArrayList<>();
        List<CommunityCommentDto> content = jdbc.query("""
                select c.id, c.author_id, c.content, c.created_at, up.full_name, up.avatar_url, up.profile_key,
                       count(*) over() as total
                  from samaj_community_comments c
                  left join samaj_user_profiles up on up.user_id = c.author_id
                 where c.post_id = ?
                 order by c.created_at asc, c.id asc
                 limit ? offset ?
                """, (rs, i) -> {
            raw.add(new Object[]{rs.getLong("total")});
            return new CommunityCommentDto(
                    rs.getLong("id"),
                    postId,
                    rs.getObject("author_id", UUID.class).toString(),
                    rs.getString("content"),
                    iso(rs.getTimestamp("created_at")),
                    displayName(rs.getString("full_name"), rs.getString("profile_key")),
                    rs.getString("avatar_url")
            );
        }, postId, s, (long) p * s);
        long total;
        if (!raw.isEmpty()) {
            total = (Long) raw.get(0)[0];
        } else {
            Boolean exists = jdbc.queryForObject("select exists(select 1 from samaj_community_posts where id = ?)", Boolean.class, postId);
            if (!Boolean.TRUE.equals(exists)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Post not found");
            }
            Long n = p == 0 ? Long.valueOf(0)
                    : jdbc.queryForObject("select count(*) from samaj_community_comments where post_id = ?", Long.class, postId);
            total = n == null ? 0 : n;
        }
        int totalPages = (int) ((total + s - 1) / s);
        return new PageResponse<>(content, total, totalPages, p, s);
    }

    // ------------------------------------------------------------------ helpers

    private record PostRowDto(CommunityPostDto dto, Instant createdAtInstant) {
    }

    private PostRowDto mapPost(ResultSet rs) throws SQLException {
        long id = rs.getLong(1);
        UUID aid = rs.getObject(2, UUID.class);
        Timestamp created = rs.getTimestamp(12);
        Timestamp updated = rs.getTimestamp(13);
        CommunityPostDto dto = new CommunityPostDto(
                id,
                aid.toString(),
                displayName(rs.getString(14), rs.getString(16)),
                rs.getString(15),
                rs.getString(3),
                rs.getString(4),
                readJsonList(rs.getString(5)),
                readJsonList(rs.getString(6)),
                parseTags(rs.getString("tags_json")),
                parseMedia(rs.getString("media_json")),
                rs.getInt(7),
                rs.getInt(8),
                rs.getInt(9),
                rs.getInt(10),
                rs.getInt(11),
                iso(created),
                iso(updated),
                rs.getBoolean("liked"),
                rs.getBoolean("saved")
        );
        return new PostRowDto(dto, created == null ? null : created.toInstant());
    }

    List<CommunityPostMediaDto> parseMedia(String json) {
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
            // malformed aggregate: show the post without media rather than failing the page
        }
        return out;
    }

    List<CommunityPostTagDto> parseTags(String json) {
        List<CommunityPostTagDto> out = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return out;
        }
        try {
            for (JsonNode n : objectMapper.readTree(json)) {
                out.add(new CommunityPostTagDto(n.path("id").asLong(), n.path("name").asText(""), n.path("slug").asText("")));
            }
        } catch (Exception ignored) {
            // see parseMedia
        }
        return out;
    }

    private List<String> readJsonList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }

    static String displayName(String fullName, String profileKey) {
        if (fullName != null && !fullName.isBlank()) {
            return fullName;
        }
        if (profileKey != null && !profileKey.isBlank()) {
            return profileKey;
        }
        return "Member";
    }

    static String iso(Timestamp t) {
        return t == null ? null : DateTimeFormatter.ISO_INSTANT.format(t.toInstant());
    }

    static String cursorOf(Instant createdAt, long id) {
        if (createdAt == null) {
            return null;
        }
        long micros = createdAt.getEpochSecond() * 1_000_000L + createdAt.getNano() / 1000L;
        return micros + "_" + id;
    }

    private static long[] parseCursor(String cursor) {
        try {
            int i = cursor.indexOf('_');
            return new long[]{Long.parseLong(cursor.substring(0, i)), Long.parseLong(cursor.substring(i + 1))};
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor");
        }
    }
}
