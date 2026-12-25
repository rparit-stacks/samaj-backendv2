package com.rps.samaj.user.web;

import com.rps.samaj.api.dto.UserProfileDtos;
import com.rps.samaj.user.service.UserProfileApiService;
import com.rps.samaj.user.service.UserQualificationService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/users/me")
public class MeUserController {

    private final UserProfileApiService userProfileApiService;
    private final UserQualificationService qualificationService;

    public MeUserController(UserProfileApiService userProfileApiService, UserQualificationService qualificationService) {
        this.userProfileApiService = userProfileApiService;
        this.qualificationService = qualificationService;
    }

    @GetMapping("/education")
    public List<UserProfileDtos.EducationResponse> listEducation(Authentication auth) {
        return qualificationService.listEducation(requireUser(auth));
    }

    @PostMapping("/education")
    public UserProfileDtos.EducationResponse addEducation(Authentication auth, @RequestBody UserProfileDtos.EducationRequest body) {
        return qualificationService.addEducation(requireUser(auth), body);
    }

    @PutMapping("/education/{id}")
    public UserProfileDtos.EducationResponse updateEducation(
            Authentication auth, @PathVariable("id") UUID id, @RequestBody UserProfileDtos.EducationRequest body) {
        return qualificationService.updateEducation(requireUser(auth), id, body);
    }

    @DeleteMapping("/education/{id}")
    public void deleteEducation(Authentication auth, @PathVariable("id") UUID id) {
        qualificationService.deleteEducation(requireUser(auth), id);
    }

    @GetMapping("/exam-interests")
    public List<UserProfileDtos.ExamInterestResponse> listExamInterests(Authentication auth) {
        return qualificationService.listExamInterests(requireUser(auth));
    }

    @PostMapping("/exam-interests")
    public UserProfileDtos.ExamInterestResponse addExamInterest(Authentication auth, @RequestBody UserProfileDtos.ExamInterestRequest body) {
        return qualificationService.addExamInterest(requireUser(auth), body);
    }

    @PutMapping("/exam-interests/{id}")
    public UserProfileDtos.ExamInterestResponse updateExamInterest(
            Authentication auth, @PathVariable("id") UUID id, @RequestBody UserProfileDtos.ExamInterestRequest body) {
        return qualificationService.updateExamInterest(requireUser(auth), id, body);
    }

    @DeleteMapping("/exam-interests/{id}")
    public void deleteExamInterest(Authentication auth, @PathVariable("id") UUID id) {
        qualificationService.deleteExamInterest(requireUser(auth), id);
    }

    @GetMapping("/profile")
    public UserProfileDtos.UserProfileResponse getProfile(Authentication auth) {
        return userProfileApiService.getMyProfile(requireUser(auth));
    }

    @PutMapping("/profile")
    public UserProfileDtos.UserProfileResponse putProfile(
            Authentication auth,
            @RequestBody UserProfileDtos.UserProfilePatch body
    ) {
        return userProfileApiService.patchMyProfile(requireUser(auth), body);
    }

    @GetMapping("/family")
    public List<UserProfileDtos.FamilyMemberResponse> family(Authentication auth) {
        return userProfileApiService.listFamily(requireUser(auth));
    }

    @PostMapping("/family")
    public UserProfileDtos.FamilyMemberResponse addFamily(
            Authentication auth,
            @RequestBody UserProfileDtos.FamilyMemberRequest body
    ) {
        return userProfileApiService.addFamily(requireUser(auth), body);
    }

    @PutMapping("/family/{id}")
    public UserProfileDtos.FamilyMemberResponse updateFamily(
            Authentication auth,
            @PathVariable("id") UUID memberId,
            @RequestBody UserProfileDtos.FamilyMemberRequest body
    ) {
        return userProfileApiService.updateFamily(requireUser(auth), memberId, body);
    }

    @DeleteMapping("/family/{id}")
    public void deleteFamily(Authentication auth, @PathVariable("id") UUID memberId) {
        userProfileApiService.deleteFamily(requireUser(auth), memberId);
    }

    @GetMapping("/settings")
    public UserProfileDtos.UserSettingsResponse getSettings(Authentication auth) {
        return userProfileApiService.getSettings(requireUser(auth));
    }

    @PutMapping("/settings")
    public UserProfileDtos.UserSettingsResponse putSettings(
            Authentication auth,
            @RequestBody UserProfileDtos.UserSettingsResponse body
    ) {
        return userProfileApiService.putSettings(requireUser(auth), body);
    }

    @GetMapping("/privacy")
    public UserProfileDtos.PrivacySettingsResponse getPrivacy(Authentication auth) {
        return userProfileApiService.getPrivacy(requireUser(auth));
    }

    @PutMapping("/privacy")
    public UserProfileDtos.PrivacySettingsResponse putPrivacy(
            Authentication auth,
            @RequestBody UserProfileDtos.PrivacyPatch body
    ) {
        return userProfileApiService.patchPrivacy(requireUser(auth), body);
    }

    @GetMapping("/security")
    public UserProfileDtos.SecuritySettingsResponse getSecurity(Authentication auth) {
        return userProfileApiService.getSecurity(requireUser(auth));
    }

    @PutMapping("/security")
    public UserProfileDtos.SecuritySettingsResponse putSecurity(
            Authentication auth,
            @RequestBody UserProfileDtos.SecurityPatch body
    ) {
        return userProfileApiService.patchSecurity(requireUser(auth), body);
    }

    private static UUID requireUser(Authentication auth) {
        if (auth == null || !(auth.getPrincipal() instanceof UUID u)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }
        return u;
    }
}
