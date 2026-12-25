-- V7: community feed performance (additive, idempotent: indexes only, no data or column changes)

-- Keyset paging of the feed: order by (created_at desc, id desc)
CREATE INDEX IF NOT EXISTS idx_community_posts_created_id
    ON samaj_community_posts (created_at DESC, id DESC);

-- Profile page / author filter with the same ordering
CREATE INDEX IF NOT EXISTS idx_community_posts_author_created_id
    ON samaj_community_posts (author_id, created_at DESC, id DESC);

-- Comments of a post in reading order
CREATE INDEX IF NOT EXISTS idx_community_comments_post_created
    ON samaj_community_comments (post_id, created_at, id);

CREATE INDEX IF NOT EXISTS idx_community_comments_author
    ON samaj_community_comments (author_id);

-- Media of a post (feed aggregates media per post)
CREATE INDEX IF NOT EXISTS idx_community_post_media_post_sort
    ON samaj_community_post_media (post_id, sort_order, id);

-- "Saved" tab and liked/saved-by-me lookups (the unique (post_id, user_id) constraints cover the other direction)
CREATE INDEX IF NOT EXISTS idx_post_saves_user_post
    ON samaj_post_saves (user_id, post_id);

CREATE INDEX IF NOT EXISTS idx_post_likes_user_post
    ON samaj_post_likes (user_id, post_id);

-- Tag filter and tag popularity (the unique (post_id, tag_id) constraint covers post -> tags)
CREATE INDEX IF NOT EXISTS idx_post_tags_tag_post
    ON samaj_post_tags (tag_id, post_id);

-- Reports: per post (delete cascade in code) and admin queue
CREATE INDEX IF NOT EXISTS idx_community_reports_post
    ON samaj_community_post_reports (post_id);

CREATE INDEX IF NOT EXISTS idx_community_reports_status_created
    ON samaj_community_post_reports (status, created_at DESC);
