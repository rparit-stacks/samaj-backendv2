package com.rps.samaj.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;

public final class ExamDtos {

    private ExamDtos() {
    }

    public record PageResponse<T>(List<T> content, long totalElements, int totalPages, int number, int size) {
    }

    public record ExamResponse(
            String id,
            String title,
            String description,
            String type,
            String notificationDate,
            String lastDate,
            String examDate,
            String eligibility,
            String applyUrl,
            boolean expired,
            boolean saved,
            boolean alertEnabled,
            String createdAt,
            String updatedAt,
            JsonNode paper,
            List<ExamDocumentResponse> documents,
            int documentCount
    ) {
    }

    public record ExamDocumentResponse(String id, String title, String url, String fileName, Long sizeBytes) {
    }

    public record ExamDocumentCreateRequest(
            @NotBlank @Size(max = 255) String title,
            @NotBlank @Size(max = 2000) String url,
            @NotBlank @Size(max = 255) String fileName,
            Long sizeBytes
    ) {
    }

    public record ExamDocumentUpdateRequest(@NotBlank @Size(max = 255) String title) {
    }

    public record MessageResponse(String message) {
    }

    public record ExamCreateRequest(
            @NotBlank String title,
            @NotBlank String description,
            @NotBlank String type,
            String notificationDate,
            String lastDate,
            String examDate,
            String eligibility,
            String applyUrl,
            boolean expired,
            JsonNode paper
    ) {
    }

    public record ExamUpdateRequest(
            String title,
            String description,
            String type,
            String notificationDate,
            String lastDate,
            String examDate,
            String eligibility,
            String applyUrl,
            Boolean expired,
            JsonNode paper
    ) {
    }
}
