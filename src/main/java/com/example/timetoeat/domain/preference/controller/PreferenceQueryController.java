package com.example.timetoeat.domain.preference.controller;

import com.example.timetoeat.domain.preference.dto.response.PreferenceMetaResponse;
import com.example.timetoeat.domain.preference.dto.response.PreferenceSummaryResponse;
import com.example.timetoeat.domain.preference.service.PreferenceQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import com.example.timetoeat.global.auth.LoginMemberId;
import org.springframework.web.bind.annotation.*;

@RequiredArgsConstructor
@RestController
@RequestMapping("/api/v1/preferences")
@PreAuthorize("isAuthenticated()")
public class PreferenceQueryController {

    private final PreferenceQueryService queryService;

    @GetMapping("/me")
    public PreferenceSummaryResponse myPreferences(
            @LoginMemberId Long meId
    ) {
        return queryService.getMySummary(meId);
    }

    @GetMapping("/me/meta")
    public PreferenceMetaResponse myPreferenceMeta(
            @LoginMemberId Long meId
    ) {
        return queryService.getMyMeta(meId);
    }
}
