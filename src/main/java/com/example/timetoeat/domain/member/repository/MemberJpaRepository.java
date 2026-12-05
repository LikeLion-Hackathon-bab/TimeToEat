package com.example.timetoeat.domain.member.repository;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface MemberJpaRepository extends JpaRepository<MemberEntity, Long> {

    Optional<MemberEntity> findByEmail(String email);

    List<MemberEntity> findByEmailIn(java.util.Collection<String> emails);

    long countByIdIn(java.util.Collection<Long> ids);

    /** 회원 행을 쓰기 잠금으로 읽는다(select … for update). 같은 회원의 동시 요청을 한 줄로 세울 때 쓴다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from MemberEntity m where m.id = :id")
    Optional<MemberEntity> findByIdForUpdate(@Param("id") Long id);

    /** 관리자 정지·해제. 상태 칸만 바꿔 다른 요청이 고친 칸을 덮어쓰지 않는다. 탈퇴 회원은 바꾸지 않는다. */
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @Query("""
            update MemberEntity m set m.status = :next, m.statusChangedAt = :at
            where m.id = :id and (m.status is null or m.status <> com.example.timetoeat.domain.member.entity.MemberStatus.WITHDRAWN)
            """)
    int updateStatus(@Param("id") Long id, @Param("next") com.example.timetoeat.domain.member.entity.MemberStatus next,
                     @Param("at") java.time.LocalDateTime at);

    /** 두 회원 행을 작은 id부터 잠근다. 차단·초대·코드 등록이 같은 순서로 잠가 교착 없이 한 줄로 선다. */
    @Query(value = "select id from member where id in (:low, :high) order by id for update", nativeQuery = true)
    List<Long> lockPairInIdOrder(@Param("low") Long low, @Param("high") Long high);

    /** 요청마다 부르는 세션 번호 조회. 회원 행 전체를 읽지 않고 한 칸만 읽는다. */
    @Query("select m.sessionVersion from MemberEntity m where m.id = :id")
    Optional<Integer> findSessionVersionById(@Param("id") Long id);

    /** 모든 기기 로그아웃. 지금까지 나간 access 토큰을 모두 낡은 것으로 만든다. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update MemberEntity m set m.sessionVersion = m.sessionVersion + 1 where m.id = :id")
    int increaseSessionVersion(@Param("id") Long id);

    /** 회원 상태만 읽는다(토큰 필터가 요청마다 부름). 회원이 없으면 비어 있다. */
    @Query("select m.status from MemberEntity m where m.id = :id")
    Optional<com.example.timetoeat.domain.member.entity.MemberStatus> findStatusById(@Param("id") Long id);

    /**
     * 닉네임 검색(#352). pattern 은 '%'·'_'·'!' 앞에 '!'를 붙여 이스케이프한 뒤 앞뒤에 % 를 붙여 넘긴다.
     * 이스케이프 문자를 '\\'로 두면 MySQL 문자열 안에서 따옴표를 먹어 SQL이 깨진다.
     * 탈퇴·정지 회원(status ≠ ACTIVE)과 가입(약관·온보딩)을 마치지 않은 회원은 나오지 않는다(#500).
     * 정확히 같은 이름 → 앞부분이 같은 이름 → 나머지, 같으면 id 순.
     */
    @Query("""
            select m from MemberEntity m
            where m.id <> :me and m.status = com.example.timetoeat.domain.member.entity.MemberStatus.ACTIVE
              and m.username like :pattern escape '!'
              and (exists (select 1 from MemberPreferenceProfile p where p.id = m.id)
                   or exists (select 1 from MemberFoodPreference f where f.member.id = m.id))
            order by case when m.username = :exact then 0 when m.username like :prefix escape '!' then 1 else 2 end, m.id
            """)
    List<MemberEntity> searchByUsername(@Param("me") Long me, @Param("exact") String exact,
                                        @Param("prefix") String prefix, @Param("pattern") String pattern,
                                        org.springframework.data.domain.Pageable page);

    /**
     * ids 중 가입을 마친 회원 id. 가입 저장이 취향 프로필 행을 만든다. 그 행 없이 취향만 넣어 둔 회원(시연 계정 등)도 마친 것으로 본다
     * (로그인 뒤 온보딩으로 보낼지 정하는 LoginSuccessHandler 와 같은 기준). 카카오 로그인만 하고 나간 회원은 빠진다(#500).
     */
    @Query("""
            select m.id from MemberEntity m
            where m.id in :ids
              and (exists (select 1 from MemberPreferenceProfile p where p.id = m.id)
                   or exists (select 1 from MemberFoodPreference f where f.member.id = m.id))
            """)
    List<Long> findOnboardedIds(@Param("ids") java.util.Collection<Long> ids);
}
