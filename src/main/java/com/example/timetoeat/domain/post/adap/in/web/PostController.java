package com.example.timetoeat.domain.post.adap.in.web;

import com.example.timetoeat.domain.post.application.port.in.command.CreatePostCommand;
import com.example.timetoeat.domain.post.application.port.in.command.UpdatePostCommand;
import com.example.timetoeat.domain.post.application.port.in.usecase.EditPostUseCase;
import com.example.timetoeat.domain.post.application.port.in.usecase.GetPostUseCase;
import com.example.timetoeat.domain.post.application.port.dto.request.PostUpdateReq;
import com.example.timetoeat.domain.post.application.port.in.usecase.PostUseCase;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import com.example.timetoeat.domain.post.application.port.dto.request.PostReq;
import com.example.timetoeat.domain.post.application.port.dto.response.PostRes;
import com.example.timetoeat.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/posts")
@RequiredArgsConstructor
@Tag(name = "공지 API")
public class PostController {

    private final PostUseCase postUseCase;
    private final GetPostUseCase getPostUseCase;
    private final EditPostUseCase editPostUseCase;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "공지 작성 API")
    public ApiResponse<Object> createPost(
            @AuthenticationPrincipal(expression = "memberId") Long memberId,
            @Valid @RequestBody PostReq postReq
    ) {
        if (memberId == null) {
            throw new IllegalStateException("로그인이 필요한 서비스입니다.");
        }

        CreatePostCommand command = new CreatePostCommand(
                postReq.targetCount(),
                postReq.meetingAt(),
                postReq.location(),
                postReq.message(),
                postReq.approval()
        );
        command.validateSelf();

        postUseCase.create(new MemberId(memberId), command);

        return ApiResponse.success("공고가 성공적으로 등록되었습니다.");
    }

    @PostMapping("/{postId}/close")
    @Operation(summary = "공지 마감 API")
    public ApiResponse<Object> closePost(
            @AuthenticationPrincipal(expression = "memberId") Long memberId,
            @PathVariable Long postId
    ) {
        if (memberId == null) {
            throw new IllegalStateException("로그인이 필요한 서비스입니다.");
        }
        String result = postUseCase.close(new MemberId(memberId), new PostId(postId));

        return ApiResponse.success(result);
    }

    @PatchMapping("/{postId}")
    @Operation(summary = "공지 수정 API (작성자, 모집 중일 때. 바꿀 칸과 version 을 보낸다)")
    public ApiResponse<PostRes> updatePost(
            @AuthenticationPrincipal(expression = "memberId") Long memberId,
            @PathVariable Long postId,
            @Valid @RequestBody PostUpdateReq req
    ) {
        if (memberId == null) {
            throw new IllegalStateException("로그인이 필요한 서비스입니다.");
        }
        var command = new UpdatePostCommand(req.message(), req.meetingAt(), req.location(), req.targetCount(), req.version());
        return ApiResponse.success(editPostUseCase.update(new MemberId(memberId), new PostId(postId), command));
    }

    @PostMapping("/{postId}/cancel")
    @Operation(summary = "공지 취소 API (작성자, 확정 전. 참여자에게 알리고 대기실을 닫는다)")
    public ApiResponse<PostRes> cancelPost(
            @AuthenticationPrincipal(expression = "memberId") Long memberId,
            @PathVariable Long postId
    ) {
        if (memberId == null) {
            throw new IllegalStateException("로그인이 필요한 서비스입니다.");
        }
        return ApiResponse.success(editPostUseCase.cancel(new MemberId(memberId), new PostId(postId)));
    }

    @DeleteMapping("/{postId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "공지 삭제 API (작성자, 모집 중이고 참여자 없을 때)")
    public void deletePost(
            @AuthenticationPrincipal(expression = "memberId") Long memberId,
            @PathVariable Long postId
    ) {
        if (memberId == null) {
            throw new IllegalStateException("로그인이 필요한 서비스입니다.");
        }
        postUseCase.delete(new MemberId(memberId), new PostId(postId));
    }

    @GetMapping("/{postId}")
    @Operation(summary = "공지 단건 조회 API (마감·만료 포함, status·closeReason 로 사유 구분)")
    public ApiResponse<PostRes> getPost(
            @PathVariable Long postId,
            @AuthenticationPrincipal(expression = "memberId") Long memberId) {
        return ApiResponse.success(getPostUseCase.getPost(new PostId(postId), memberId));
    }

    @GetMapping
    @Operation(summary = "공지 전체 조회 API")
    public ApiResponse<List<PostRes>> getPosts(
            @AuthenticationPrincipal(expression = "memberId") Long memberId,
            // true 면 다시 열릴 수 있는 마감 공고도 뒤에 붙인다(빈자리 알림, #404). 없으면 예전처럼 모집 중만
            @RequestParam(name = "includeFull", defaultValue = "false") boolean includeFull)
    {
        List<PostRes> posts = getPostUseCase.getPosts(memberId, includeFull);
        return ApiResponse.success(posts);
    }
}
