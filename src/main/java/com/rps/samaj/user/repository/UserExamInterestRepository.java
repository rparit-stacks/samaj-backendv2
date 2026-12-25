package com.rps.samaj.user.repository;

import com.rps.samaj.user.model.UserExamInterest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserExamInterestRepository extends JpaRepository<UserExamInterest, UUID> {

    List<UserExamInterest> findByUserIdOrderByCreatedAtDesc(UUID userId);

    Optional<UserExamInterest> findByIdAndUserId(UUID id, UUID userId);

    long countByUserId(UUID userId);
}
