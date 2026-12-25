package com.rps.samaj.community;

import com.rps.samaj.notification.PublicNotificationPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.util.UUID;

/** Best-effort work that must never delay or fail a community request. Runs on the bounded communityExecutor. */
@Component
public class CommunityAsyncTasks {

    private static final Logger log = LoggerFactory.getLogger(CommunityAsyncTasks.class);

    private final PublicNotificationPublisher notificationPublisher;
    private final JdbcTemplate jdbc;

    public CommunityAsyncTasks(PublicNotificationPublisher notificationPublisher, DataSource dataSource) {
        this.notificationPublisher = notificationPublisher;
        this.jdbc = new JdbcTemplate(dataSource);
    }

    @Async("communityExecutor")
    public void afterPostCreated(long postId, UUID authorId, String content) {
        try {
            notificationPublisher.onCommunityPostCreated(postId, authorId, content);
        } catch (Exception e) {
            log.warn("Post-created notifications failed for post {}: {}", postId, e.toString());
        }
    }

    @Async("communityExecutor")
    public void bumpView(long postId) {
        try {
            jdbc.update("update samaj_community_posts set view_count = coalesce(view_count, 0) + 1 where id = ?", postId);
        } catch (Exception e) {
            log.debug("view counter failed for post {}: {}", postId, e.toString());
        }
    }

    @Async("communityExecutor")
    public void bumpShare(long postId) {
        try {
            jdbc.update("update samaj_community_posts set share_count = coalesce(share_count, 0) + 1 where id = ?", postId);
        } catch (Exception e) {
            log.debug("share counter failed for post {}: {}", postId, e.toString());
        }
    }
}
