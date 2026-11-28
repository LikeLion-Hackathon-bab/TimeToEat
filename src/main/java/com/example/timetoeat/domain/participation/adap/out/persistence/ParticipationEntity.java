package com.example.timetoeat.domain.participation.adap.out.persistence;

import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
// 같은 회원이 같은 공고에 두 번 참여하지 못하게 DB도 막는다. 앱은 공고 행 잠금 뒤 중복을 확인하고, 이 제약은 마지막 방어다.
// 기존 DB 는 db/participation_unique.sql 로 적용한다.
@Table(name = "participation",
        uniqueConstraints = @UniqueConstraint(name = "uk_participation_post_member", columnNames = {"post_id", "member_id"}))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Getter
public class ParticipationEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "post_id", nullable = false)
    private PostEntity post;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id", nullable = false)
    private MemberEntity member;

    public ParticipationEntity(PostEntity post, MemberEntity member) {
        this.post = post;
        this.member = member;
    }
}
