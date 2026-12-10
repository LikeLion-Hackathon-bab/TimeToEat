package com.example.timetoeat.domain.block.controller;

import com.example.timetoeat.domain.block.dto.BlockedMemberResponse;
import com.example.timetoeat.domain.block.service.BlockCommandService;
import com.example.timetoeat.global.common.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import com.example.timetoeat.global.auth.LoginMemberId;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/blocks")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class BlockController {
    private final BlockCommandService blockService;

    @GetMapping
    public ApiResponse<List<BlockedMemberResponse>> myBlocks(@LoginMemberId Long meId) {
        return ApiResponse.success(blockService.myBlocks(meId));
    }

    @PutMapping("/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void block(@LoginMemberId Long meId, @PathVariable Long memberId) {
        blockService.block(meId, memberId);
    }

    @DeleteMapping("/{memberId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unblock(@LoginMemberId Long meId, @PathVariable Long memberId) {
        blockService.unblock(meId, memberId);
    }
}
