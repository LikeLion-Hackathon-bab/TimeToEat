package com.example.timetoeat.domain.friend.service;

import com.example.timetoeat.domain.block.service.BlockQueryService;
import com.example.timetoeat.domain.friend.dto.response.FriendRelation;
import com.example.timetoeat.domain.friend.dto.response.MemberCardResponse;
import com.example.timetoeat.domain.friend.entity.FriendRequest;
import com.example.timetoeat.domain.friend.exception.FriendErrorCode;
import com.example.timetoeat.domain.friend.repository.FriendRequestRepository;
import com.example.timetoeat.domain.friend.repository.FriendUnlinkRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 회원 검색과 친구 추천(#352). 나와 차단 관계(어느 쪽이든)인 회원과 가입을 마치지 않은 회원(#500)은 보이지 않는다.
 * 결과에는 id·닉네임·프로필 사진·관계·함께 아는 친구 수만 준다(이메일·카카오 id 없음). 2~20자(2자는 앞부분 일치만), 최대 20명, 회원당 분당 60번·하루 300번.
 * 결과마다 관계(친구·요청 보냄·요청 받음·없음)와 함께 아는 친구 수를 붙여, 동명이인을 화면에서 구분하게 한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemberSearchService {

    static final int MIN_QUERY = 2;
    static final int MAX_QUERY = 20;
    static final int CONTAINS_FROM = 3;
    static final int SEARCH_LIMIT = 20;
    static final int SUGGESTION_LIMIT = 10;

    private final MemberJpaRepository members;
    private final FriendDirectory directory;
    private final FriendRequestRepository requests;
    private final BlockQueryService blockQuery;
    private final FriendRequestService requestService;
    private final FriendUnlinkRepository unlinkRepo;
    private final MemberSearchRateLimiter rateLimiter;

    public List<MemberCardResponse> search(Long me, String rawQuery) {
        String q = rawQuery == null ? "" : rawQuery.strip();
        int len = q.codePointCount(0, q.length());
        if (len < MIN_QUERY || len > MAX_QUERY) throw new CustomException(FriendErrorCode.SEARCH_QUERY_INVALID);
        if (!rateLimiter.tryAcquire(me)) throw new CustomException(FriendErrorCode.SEARCH_TOO_FAST);
        String escaped = escapeLike(q);
        Set<Long> blocked = blockQuery.blockedEitherWay(me);
        // 차단 관계를 뺀 뒤에도 20명이 차도록 넉넉히 읽는다
        // 2자는 앞부분 일치만, 3자부터 포함 검색. 짧은 검색어로 회원 목록을 훑기 어렵게 한다
        String pattern = len < CONTAINS_FROM ? escaped + "%" : "%" + escaped + "%";
        List<MemberEntity> found = members.searchByUsername(me, q, escaped + "%", pattern,
                PageRequest.of(0, SEARCH_LIMIT + Math.min(blocked.size(), 50)));
        List<MemberEntity> visible = found.stream().filter(m -> !blocked.contains(m.getId())).limit(SEARCH_LIMIT).toList();
        return cards(me, visible);
    }

    /** 함께 아는 친구가 1명 이상인 비친구(차단·끊은 상대 제외). 많은 순, 같으면 최근 가입(큰 id) 순, 최대 10명. */
    public List<MemberCardResponse> suggestions(Long me) {
        List<Long> myFriends = directory.friendIdsOf(me);
        if (myFriends.isEmpty()) return List.of();
        Set<Long> mine = new HashSet<>(myFriends);
        Set<Long> blocked = blockQuery.blockedEitherWay(me);
        // 친구를 끊은 상대는 추천하지 않는다(검색으로는 찾을 수 있다)
        Set<Long> unlinked = new HashSet<>(unlinkRepo.findUnlinkedIds(me));
        Map<Long, Integer> mutualCount = new HashMap<>();
        // 친구마다 friendIdsOf 를 부르던 N+1(친구 30명이면 SQL 약 200개)을 묶음 조회 한 번으로 바꾼다
        Map<Long, List<Long>> friendsOfFriends = directory.friendIdsOfMany(myFriends);
        for (Long f : myFriends) {
            for (Long c : friendsOfFriends.getOrDefault(f, List.of())) {
                if (c.equals(me) || mine.contains(c) || blocked.contains(c) || unlinked.contains(c)) continue;
                mutualCount.merge(c, 1, Integer::sum);
            }
        }
        if (mutualCount.isEmpty()) return List.of();
        // 가입을 마치지 않은 회원(약관·온보딩 전에 나감)은 추천하지 않는다(#500). 10명을 자르기 전에 뺀다.
        mutualCount.keySet().retainAll(new HashSet<>(members.findOnboardedIds(mutualCount.keySet())));
        List<Long> top = mutualCount.entrySet().stream()
                .sorted(Map.Entry.<Long, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())))
                .limit(SUGGESTION_LIMIT).map(Map.Entry::getKey).toList();
        if (top.isEmpty()) return List.of();
        Map<Long, MemberEntity> byId = members.findAllById(top).stream().collect(Collectors.toMap(MemberEntity::getId, Function.identity()));
        Map<Long, FriendRequest> pending = pendingByOther(me);
        List<MemberCardResponse> out = new ArrayList<>();
        for (Long id : top) {
            MemberEntity m = byId.get(id);
            if (m == null) continue;
            out.add(card(me, m, false, pending.get(id), mutualCount.get(id)));
        }
        return out;
    }

    private List<MemberCardResponse> cards(Long me, List<MemberEntity> list) {
        if (list.isEmpty()) return List.of();
        Set<Long> mine = new HashSet<>(directory.friendIdsOf(me));
        Map<Long, FriendRequest> pending = pendingByOther(me);
        // 행마다 areFriends·friendIdsOf 를 부르던 N+1 을 묶음 조회로 바꾼다. 30명에서 잘린 친구도 친구로 보인다(exact)
        Set<Long> exact = directory.exactFriendIds(me);
        Map<Long, List<Long>> theirs = mine.isEmpty() ? Map.of()
                : directory.friendIdsOfMany(list.stream().map(MemberEntity::getId).toList());
        List<MemberCardResponse> out = new ArrayList<>(list.size());
        for (MemberEntity m : list) {
            boolean friend = mine.contains(m.getId()) || exact.contains(m.getId());
            out.add(card(me, m, friend, pending.get(m.getId()),
                    FriendRequestService.mutual(mine, theirs.getOrDefault(m.getId(), List.of()))));
        }
        return out;
    }

    private MemberCardResponse card(Long me, MemberEntity m, boolean friend, FriendRequest pending, int mutual) {
        FriendRelation rel = friend ? FriendRelation.FRIEND
                : pending == null ? FriendRelation.NONE
                : pending.getRequesterId().equals(me) ? FriendRelation.SENT : FriendRelation.RECEIVED;
        Long requestId = (rel == FriendRelation.SENT || rel == FriendRelation.RECEIVED) ? pending.getId() : null;
        return new MemberCardResponse(m.getId(), m.getUsername(), m.getProfileImageUrl(), rel, requestId, mutual);
    }

    private Map<Long, FriendRequest> pendingByOther(Long me) {
        Map<Long, FriendRequest> map = new HashMap<>();
        for (FriendRequest r : requests.findPendingInvolving(me)) map.put(r.otherThan(me), r);
        return map;
    }

    static String escapeLike(String s) {
        return s.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }
}
