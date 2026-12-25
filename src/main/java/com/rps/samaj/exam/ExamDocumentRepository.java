package com.rps.samaj.exam;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ExamDocumentRepository extends JpaRepository<ExamDocument, UUID> {

    List<ExamDocument> findByExamIdOrderBySortOrderAscCreatedAtAsc(UUID examId);

    List<ExamDocument> findByExamIdInOrderBySortOrderAscCreatedAtAsc(Collection<UUID> examIds);

    long countByExamId(UUID examId);

    void deleteByExamId(UUID examId);
}
