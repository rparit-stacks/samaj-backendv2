package com.rps.samaj.exam;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "samaj_exam_documents")
public class ExamDocument {

    @Id
    @Column(name = "id")
    private UUID id;

    @Column(name = "exam_id", nullable = false)
    private UUID examId;

    @Column(name = "title", nullable = false, length = 255)
    private String title;

    @Column(name = "file_url", nullable = false, length = 2000)
    private String fileUrl;

    @Column(name = "file_name", nullable = false, length = 255)
    private String fileName;

    @Column(name = "size_bytes")
    private Long sizeBytes;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "created_at")
    private Instant createdAt;

    protected ExamDocument() {
    }

    public ExamDocument(UUID id, UUID examId, String title, String fileUrl, String fileName, Long sizeBytes, int sortOrder) {
        this.id = id;
        this.examId = examId;
        this.title = title;
        this.fileUrl = fileUrl;
        this.fileName = fileName;
        this.sizeBytes = sizeBytes;
        this.sortOrder = sortOrder;
        this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getExamId() { return examId; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getFileUrl() { return fileUrl; }
    public String getFileName() { return fileName; }
    public Long getSizeBytes() { return sizeBytes; }
    public int getSortOrder() { return sortOrder; }
    public Instant getCreatedAt() { return createdAt; }
}
