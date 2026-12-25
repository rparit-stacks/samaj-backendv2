package com.rps.samaj.user.service;

import com.rps.samaj.api.dto.UserProfileDtos;
import com.rps.samaj.user.model.UserEducation;
import com.rps.samaj.user.model.UserExamInterest;
import com.rps.samaj.user.model.UserStatus;
import com.rps.samaj.user.repository.UserEducationRepository;
import com.rps.samaj.user.repository.UserExamInterestRepository;
import com.rps.samaj.user.repository.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Owner-only CRUD for a member's education entries and competitive-exam interests. */
@Service
public class UserQualificationService {

    static final int MAX_ENTRIES = 20;
    private static final Set<String> LEVELS = Set.of(
            "10TH", "12TH", "DIPLOMA", "GRADUATE", "POST_GRADUATE", "DOCTORATE", "OTHER");
    private static final Set<String> STATUSES = Set.of("PREPARING", "INTERESTED");

    private final UserRepository userRepository;
    private final UserEducationRepository educationRepository;
    private final UserExamInterestRepository examInterestRepository;

    public UserQualificationService(UserRepository userRepository,
                                    UserEducationRepository educationRepository,
                                    UserExamInterestRepository examInterestRepository) {
        this.userRepository = userRepository;
        this.educationRepository = educationRepository;
        this.examInterestRepository = examInterestRepository;
    }

    @Transactional(readOnly = true)
    public List<UserProfileDtos.EducationResponse> listEducation(UUID userId) {
        requireActive(userId);
        return educationRepository.findByUserIdOrderByYearOfPassingDescCreatedAtDesc(userId).stream()
                .map(UserQualificationService::toDto).toList();
    }

    @Transactional
    public UserProfileDtos.EducationResponse addEducation(UUID userId, UserProfileDtos.EducationRequest req) {
        requireActive(userId);
        if (educationRepository.countByUserId(userId) >= MAX_ENTRIES) {
            throw bad("You can add at most " + MAX_ENTRIES + " qualifications");
        }
        UserEducation e = new UserEducation(UUID.randomUUID(), userId);
        apply(e, req);
        return toDto(educationRepository.save(e));
    }

    @Transactional
    public UserProfileDtos.EducationResponse updateEducation(UUID userId, UUID id, UserProfileDtos.EducationRequest req) {
        requireActive(userId);
        UserEducation e = educationRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Qualification not found"));
        apply(e, req);
        e.touch();
        return toDto(educationRepository.save(e));
    }

    @Transactional
    public void deleteEducation(UUID userId, UUID id) {
        requireActive(userId);
        UserEducation e = educationRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Qualification not found"));
        educationRepository.delete(e);
    }

    @Transactional(readOnly = true)
    public List<UserProfileDtos.ExamInterestResponse> listExamInterests(UUID userId) {
        requireActive(userId);
        return examInterestRepository.findByUserIdOrderByCreatedAtDesc(userId).stream()
                .map(UserQualificationService::toDto).toList();
    }

    @Transactional
    public UserProfileDtos.ExamInterestResponse addExamInterest(UUID userId, UserProfileDtos.ExamInterestRequest req) {
        requireActive(userId);
        if (examInterestRepository.countByUserId(userId) >= MAX_ENTRIES) {
            throw bad("You can add at most " + MAX_ENTRIES + " exams");
        }
        UserExamInterest x = new UserExamInterest(UUID.randomUUID(), userId);
        apply(x, req);
        return toDto(examInterestRepository.save(x));
    }

    @Transactional
    public UserProfileDtos.ExamInterestResponse updateExamInterest(UUID userId, UUID id, UserProfileDtos.ExamInterestRequest req) {
        requireActive(userId);
        UserExamInterest x = examInterestRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Exam interest not found"));
        apply(x, req);
        return toDto(examInterestRepository.save(x));
    }

    @Transactional
    public void deleteExamInterest(UUID userId, UUID id) {
        requireActive(userId);
        UserExamInterest x = examInterestRepository.findByIdAndUserId(id, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Exam interest not found"));
        examInterestRepository.delete(x);
    }

    private void apply(UserEducation e, UserProfileDtos.EducationRequest req) {
        String level = req.level() == null ? "" : req.level().trim().toUpperCase();
        if (!LEVELS.contains(level)) {
            throw bad("Invalid education level");
        }
        String degree = clean(req.degree(), 255, "Degree / course");
        if (degree == null) {
            throw bad("Degree / course is required");
        }
        e.setLevel(level);
        e.setDegree(degree);
        e.setFieldOfStudy(clean(req.fieldOfStudy(), 255, "Field / stream"));
        e.setInstitution(clean(req.institution(), 255, "Institution"));
        e.setGrade(clean(req.grade(), 64, "Grade"));
        e.setYearOfPassing(year(req.yearOfPassing(), 1950, 2100, "Year of passing"));
    }

    private void apply(UserExamInterest x, UserProfileDtos.ExamInterestRequest req) {
        String name = clean(req.examName(), 255, "Exam name");
        if (name == null) {
            throw bad("Exam name is required");
        }
        String status = req.status() == null ? "INTERESTED" : req.status().trim().toUpperCase();
        if (!STATUSES.contains(status)) {
            throw bad("Invalid status");
        }
        UUID examId = null;
        if (req.examId() != null && !req.examId().isBlank()) {
            try {
                examId = UUID.fromString(req.examId().trim());
            } catch (IllegalArgumentException ex) {
                throw bad("Invalid exam id");
            }
        }
        x.setExamId(examId);
        x.setExamName(name);
        x.setStatus(status);
        x.setTargetYear(year(req.targetYear(), 2000, 2100, "Target year"));
    }

    private static String clean(String v, int max, String label) {
        if (v == null) {
            return null;
        }
        String t = v.trim();
        if (t.isEmpty()) {
            return null;
        }
        if (t.length() > max) {
            throw bad(label + " is too long");
        }
        return t;
    }

    private static Integer year(Integer y, int min, int max, String label) {
        if (y == null) {
            return null;
        }
        if (y < min || y > max) {
            throw bad(label + " is not valid");
        }
        return y;
    }

    private static ResponseStatusException bad(String msg) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg);
    }

    private void requireActive(UUID userId) {
        userRepository.findById(userId).filter(u -> u.getStatus() == UserStatus.ACTIVE)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found"));
    }

    private static UserProfileDtos.EducationResponse toDto(UserEducation e) {
        return new UserProfileDtos.EducationResponse(e.getId().toString(), e.getLevel(), e.getDegree(),
                e.getFieldOfStudy(), e.getInstitution(), e.getYearOfPassing(), e.getGrade());
    }

    private static UserProfileDtos.ExamInterestResponse toDto(UserExamInterest x) {
        return new UserProfileDtos.ExamInterestResponse(x.getId().toString(),
                x.getExamId() != null ? x.getExamId().toString() : null,
                x.getExamName(), x.getTargetYear(), x.getStatus());
    }
}
