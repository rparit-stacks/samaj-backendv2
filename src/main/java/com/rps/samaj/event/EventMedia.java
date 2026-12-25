package com.rps.samaj.event;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "samaj_event_media")
public class EventMedia {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false)
    private Long eventId;

    @Column(name = "kind", nullable = false, length = 16)
    private String kind;

    @Column(name = "url", nullable = false, length = 2000)
    private String url;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "created_at")
    private Instant createdAt;

    protected EventMedia() {
    }

    public EventMedia(Long eventId, String kind, String url, int sortOrder) {
        this.eventId = eventId;
        this.kind = kind;
        this.url = url;
        this.sortOrder = sortOrder;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public Long getEventId() { return eventId; }
    public String getKind() { return kind; }
    public String getUrl() { return url; }
    public int getSortOrder() { return sortOrder; }
    public Instant getCreatedAt() { return createdAt; }
}
