package com.example.timetoeat.domain.merchant.repository;

import com.example.timetoeat.domain.merchant.entity.MerchantStatus;
import com.example.timetoeat.domain.merchant.entity.OwnerNews;
import com.example.timetoeat.domain.merchant.entity.OwnerNewsStatus;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

public interface OwnerNewsRepository extends JpaRepository<OwnerNews, Long> {

    @Query("select n from OwnerNews n where n.merchant.id = :merchantId and n.status <> :deleted order by n.id desc")
    Page<OwnerNews> findMine(@Param("merchantId") Long merchantId, @Param("deleted") OwnerNewsStatus deleted, Pageable pageable);

    @Query("select count(n) from OwnerNews n where n.merchant.id = :merchantId and n.status = :posted and n.endAt > :now")
    long countLive(@Param("merchantId") Long merchantId, @Param("posted") OwnerNewsStatus posted, @Param("now") LocalDateTime now);

    /** 동네소식 목록에 합칠 글: 게시 중, 기간 안, 승인된 가게 */
    @Query("select n from OwnerNews n join fetch n.merchant m where n.status = :posted and m.status = :approved "
            + "and n.startAt <= :now and n.endAt > :now and n.kind in :kinds order by n.startAt desc, n.id desc")
    List<OwnerNews> findFeed(@Param("posted") OwnerNewsStatus posted, @Param("approved") MerchantStatus approved,
                             @Param("now") LocalDateTime now, @Param("kinds") Collection<NotificationType> kinds, Pageable pageable);

    @Query(value = "select n from OwnerNews n join fetch n.merchant where (:status is null or n.status = :status) order by n.id desc",
            countQuery = "select count(n) from OwnerNews n where (:status is null or n.status = :status)")
    Page<OwnerNews> findForAdmin(@Param("status") OwnerNewsStatus status, Pageable pageable);

    /** 지운 지 기간이 지난 소식(행을 실제로 지운다, #805) */
    @Query("select n from OwnerNews n where n.status = :status and n.updatedAt < :before order by n.id")
    List<OwnerNews> findPurgeable(@Param("status") OwnerNewsStatus status, @Param("before") LocalDateTime before, Pageable pageable);

    /** 같은 사진 주소를 쓰는 다른 소식·식사 인증 글 수. 0 일 때만 사진 파일을 지운다 */
    @Query(value = "select (select count(*) from owner_news where image_url = :url and id <> :id) "
            + "+ (select count(*) from article where image_url = :url)", nativeQuery = true)
    long countOtherImageUses(@Param("url") String url, @Param("id") Long id);
}
