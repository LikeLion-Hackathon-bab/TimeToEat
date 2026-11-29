package com.example.timetoeat.domain.plans.meeting;

import java.util.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;

@Service
@RequiredArgsConstructor
public class MeetingService {
    private final MeetingRepository meetings;
    private final ParticipationRepository participants;
    private final com.example.timetoeat.domain.post.adap.out.persistence.PostRepository posts;
    private final com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository invitations;
    private final ConfirmedInvitationRepository invitationResults;
    private final org.springframework.context.ApplicationEventPublisher events;
    private final com.example.timetoeat.domain.invitation.group.GroupInvitationStore groups;
    private final com.example.timetoeat.domain.member.repository.MemberJpaRepository members;
    record Room(long id, String location) {}
    @Transactional(readOnly=true)
    public List<Room> rooms(Long viewer) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return posts.findWaitingRooms(viewer).stream().map(p -> new Room(p.getId(), p.getLocation())).toList();
    }
    /** profileImageUrl: 내 밥약 목록·상세의 참여자 사진. 사진이 없는 회원은 null. 회원은 조회 쿼리에서 fetch join으로 이미 읽혀 있다. */
    record Person(long userId, String name, String profileImageUrl) {
        Person(MemberEntity member) { this(member.getId(), member.getUsername(), member.getProfileImageUrl()); }
    }
    record View(long id, List<Person> participants, String location, String time, String restaurant,
                boolean isCompleted, String restaurantType, String type, String detailPath) {}
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("M월 d일 HH:mm");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    record InvitationResult(LocalDateTime meetingAt, String location, String restaurant) {}

    /** 이미 다른 값으로 확정된 경우. 저장된 값을 담아 Socket이 그 값으로 진행할 수 있게 한다. */
    static class AlreadyConfirmed extends RuntimeException {
        final String message;
        final Object stored;
        AlreadyConfirmed(String message, Object stored) { super(message); this.message = message; this.stored = stored; }
    }
    record StoredRestaurant(String restaurant) {}
    record StoredInvitationResult(String meetingAt, String location, String restaurant) {}

    @Transactional
    public void record(long id, String restaurant) {
        // 공고 행을 잠근 뒤 상태를 본다. 대기실 나가기(RoomLeaveService)가 마지막 참여자를 빼고 공고를 다시 OPEN으로
        // 돌린 직후에 늦은 결과가 오면, 모집 중인 공고에 확정 결과가 붙는다. 그래서 OPEN이면 409(본문 data 없음)를 준다.
        var post = posts.findForUpdate(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "공고를 찾을 수 없습니다."));
        if (post.getStatus() == com.example.timetoeat.domain.post.domain.Status.OPEN)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "대기실이 없는 공고입니다.");
        meetings.record(id, restaurant);
        var stored = meetings.findById(id).orElseThrow().getRestaurant();
        if (!stored.equals(restaurant))
            throw new AlreadyConfirmed("이미 다른 식당으로 확정된 공고입니다.", new StoredRestaurant(stored));
        events.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingConfirmed(com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind.ANNOUNCEMENT, id)); // F25: 커밋 뒤 확정 알림
    }
    /** 개별 초대 결과 저장. 같은 값 재전송은 성공, 다른 값은 409, 수락 안 된 초대는 409, 없는 초대는 404. */
    @Transactional
    public void recordInvitation(long id, java.time.OffsetDateTime meetingAt, String location, String restaurant) {
        var invitation = invitations.findForUpdate(id) // 취소(RoomLeaveService)와 직렬화하고 커밋된 상태를 읽는다
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "초대를 찾을 수 없습니다."));
        if (invitation.getStatus() != com.example.timetoeat.domain.invitation.domain.InvitationStatus.APPROVED)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "수락된 초대가 아닙니다.");
        // 그룹 초대의 결과는 그룹에 하나만 저장한다(/invitation-groups/{id}/result)
        if (groups != null && groups.groupOf(id).isPresent())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "그룹 초대는 그룹 결과로 저장합니다.");
        // 같은 순간을 한국 벽시계로 저장(post.meeting_at과 같은 규칙). DATETIME(6) 정밀도에 맞춘다.
        var local = meetingAt.atZoneSameInstant(SEOUL).toLocalDateTime().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        invitationResults.record(id, local, location, restaurant);
        var stored = invitationResults.findById(id).orElseThrow();
        if (!stored.getMeetingAt().equals(local) || !stored.getLocation().equals(location)
                || !stored.getRestaurant().equals(restaurant))
            throw new AlreadyConfirmed("이미 다른 결과로 확정된 초대입니다.", new StoredInvitationResult(
                    stored.getMeetingAt().atZone(SEOUL).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")), stored.getLocation(), stored.getRestaurant()));
        events.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingConfirmed(com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind.INVITATION, id)); // F25: 커밋 뒤 확정 알림
    }

    /**
     * 그룹 초대 결과 저장(#399). 1:1 과 같은 규칙: 같은 값 재전송은 성공, 다른 값은 409(저장된 값),
     * 확정된 그룹이 아니거나 남은 수락자가 없으면 409(본문 data 없음), 없는 그룹은 404.
     * 그룹 행을 잠가 나가기·해산과 직렬화한다.
     */
    @Transactional
    public void recordInvitationGroup(long groupId, java.time.OffsetDateTime meetingAt, String location, String restaurant) {
        var group = groups.lock(groupId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "초대를 찾을 수 없습니다."));
        if (!group.confirmed() || groups.roster(group).size() < 2)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "대기실이 없는 그룹 초대입니다.");
        var local = meetingAt.atZoneSameInstant(SEOUL).toLocalDateTime().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var stored = groups.recordResult(groupId, local, location, restaurant);
        if (!stored.meetingAt().equals(local) || !stored.location().equals(location) || !stored.restaurant().equals(restaurant))
            throw new AlreadyConfirmed("이미 다른 결과로 확정된 초대입니다.", new StoredInvitationResult(
                    stored.meetingAt().atZone(SEOUL).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")), stored.location(), stored.restaurant()));
        events.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingConfirmed(com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind.INVITATION_GROUP, groupId)); // F25
    }

    @Transactional(readOnly=true)
    public Optional<View> invitationGroupDetail(Long viewer, long groupId) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return groupRows(viewer, groupId).stream().map(Map.Entry::getValue).findFirst();
    }

    private List<Map.Entry<LocalDateTime, View>> groupRows(long viewer, Long groupId) {
        var out = new ArrayList<Map.Entry<LocalDateTime, View>>();
        for (Long id : groups.visibleResults(viewer, groupId)) {
            var group = groups.find(id).orElse(null);
            var result = groups.result(id).orElse(null);
            if (group == null || result == null) continue;
            var people = new ArrayList<Person>();
            for (MemberEntity m : members.findAllById(groups.roster(group))) people.add(new Person(m));
            people.sort(Comparator.comparing(p -> p.userId() == group.inviterId() ? 0 : 1)); // 보낸 사람 먼저
            out.add(Map.entry(result.meetingAt(), new View(id, List.copyOf(people), result.location(),
                    result.meetingAt().format(TIME), result.restaurant(),
                    result.meetingAt().isBefore(LocalDateTime.now(SEOUL)), "",
                    "INVITATION_GROUP", "/meetings/invitation-groups/" + id)));
        }
        return out;
    }

    /** 내 밥약 목록: 공고 밥약 + 초대 밥약, 만남 시각 내림차순. */
    @Transactional(readOnly=true)
    public List<View> all(Long viewer) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var merged = new ArrayList<Map.Entry<LocalDateTime, View>>();
        merged.addAll(announcementRows(viewer, null));
        merged.addAll(invitationRows(viewer, null));
        merged.addAll(groupRows(viewer, null));
        merged.sort(Comparator.<Map.Entry<LocalDateTime, View>, LocalDateTime>comparing(Map.Entry::getKey).reversed()
                .thenComparing(e -> e.getValue().type())
                .thenComparing(e -> e.getValue().id(), Comparator.reverseOrder()));
        return merged.stream().map(Map.Entry::getValue).toList();
    }

    /** 내 밥약 수: 완료·예정. 목록({@link #all})과 같은 기준으로 센다. */
    public record Counts(int done, int planned) {}

    @Transactional(readOnly=true)
    public Counts counts(Long viewer) {
        int done = 0, planned = 0;
        for (View v : all(viewer)) {
            if (v.isCompleted()) done++; else planned++;
        }
        return new Counts(done, planned);
    }

    @Transactional(readOnly=true)
    public Optional<View> invitationDetail(Long viewer, long id) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return invitationRows(viewer, id).stream().map(Map.Entry::getValue).findFirst();
    }

    private List<Map.Entry<LocalDateTime, View>> invitationRows(long viewer, Long id) {
        return invitationResults.visible(viewer, id).stream().map(row -> {
            var i = row.getInvitation();
            var people = List.of(new Person(i.getInviter()), new Person(i.getInvitee()));
            return Map.entry(row.getMeetingAt(), new View(row.getInvitationId(), people, row.getLocation(),
                    row.getMeetingAt().format(TIME), row.getRestaurant(),
                    row.getMeetingAt().isBefore(LocalDateTime.now(SEOUL)), "",
                    "INVITATION", "/meetings/invitations/" + row.getInvitationId()));
        }).toList();
    }

    /** 공고 밥약. id가 있으면 그 공고만(상세). */
    @Transactional(readOnly=true)
    public List<View> list(Long viewer, Long id) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return announcementRows(viewer, id).stream().map(Map.Entry::getValue).toList();
    }

    private List<Map.Entry<LocalDateTime, View>> announcementRows(long viewer, Long id) {
        var rows = meetings.visible(viewer, id);
        if (rows.isEmpty()) return List.of();
        var people = new HashMap<Long, LinkedHashSet<Person>>();
        for (var row : rows) {
            var group = new LinkedHashSet<Person>();
            group.add(new Person(row.getPost().getMember()));
            people.put(row.getPostId(), group);
        }
        for (var a : participants.findMembersByPost(rows.stream().map(ConfirmedMeeting::getPostId).toList()))
            people.get(a.getPost().getId()).add(new Person(a.getMember()));
        return rows.stream().map(row -> {
            var post = row.getPost();
            return Map.entry(post.getMeetingAt(), new View(row.getPostId(), List.copyOf(people.get(row.getPostId())),
                post.getLocation(), post.getMeetingAt().format(TIME), row.getRestaurant(),
                post.getMeetingAt().isBefore(LocalDateTime.now(SEOUL)), "",
                "ANNOUNCEMENT", "/meetings/" + row.getPostId()));
        }).toList();
    }
}
