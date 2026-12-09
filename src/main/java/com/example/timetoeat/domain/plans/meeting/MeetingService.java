package com.example.timetoeat.domain.plans.meeting;

import java.util.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import com.example.timetoeat.domain.invitation.group.GroupInvitationStore;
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
    private final java.time.Clock clock; // KST. 취소 가능 여부(canCancel)를 MeetingCancelService 와 같은 시계로 본다
    private final MeetingAttendanceService attendance;
    private final com.example.timetoeat.domain.invitation.group.GroupInvitationStore groups;
    private final com.example.timetoeat.domain.member.repository.MemberJpaRepository members;
    private final MeetingPlaceRepository places; // 확정한 식당 위치(#470). 단위 시험에서는 null일 수 있다
    static final String PLACE_ANNOUNCEMENT = "ANNOUNCEMENT", PLACE_INVITATION = "INVITATION", PLACE_GROUP = "INVITATION_GROUP";
    record Room(long id, String location) {}
    @Transactional(readOnly=true)
    public List<Room> rooms(Long viewer) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return posts.findWaitingRooms(viewer).stream().map(p -> new Room(p.getId(), p.getLocation())).toList();
    }
    /**
     * profileImageUrl: 내 밥약 목록·상세의 참여자 사진. 사진이 없는 회원은 null. 회원은 조회 쿼리에서 fetch join으로 이미 읽혀 있다.
     * attended: 참석을 확인했으면 true(#345). 약속 시각 전에는 null. 못 갔다고 남긴 것과 확인 안 한 것은 둘 다 false로,
     *           다른 사람에게는 구분해 보이지 않는다(노쇼 표시를 하지 않는다).
     */
    record Person(long userId, String name, String profileImageUrl, Boolean attended) {
        Person(MemberEntity member) { this(member.getId(), member.getUsername(), member.getProfileImageUrl(), null); }
        Person withAttended(Boolean value) { return new Person(userId, name, profileImageUrl, value); }
    }
    /**
     * isCompleted: 만남 시각이 지났거나 취소됨(옛 화면도 취소된 약속을 '지난 밥약'으로 옮긴다).
     * status: CONFIRMED | CANCELLED. canCancel·canLeave: 보는 사람이 지금 할 수 있는지(#331). 화면은 이 값으로 버튼을 보인다.
     * 참석 확인(#345): completion UPCOMING | COMPLETION_PENDING | COMPLETED | NOT_COMPLETED | CANCELLED,
     * myAttendance ATTENDED | ABSENT | null(안 남김), canConfirmAttendance 지금 남길 수 있는지,
     * attendanceDeadline 확인 마감(오프셋 포함 ISO 8601), attendedCount 참석을 확인한 사람 수.
     */
    record View(long id, List<Person> participants, String location, String time, String restaurant,
                boolean isCompleted, String restaurantType, String type, String detailPath,
                String status, boolean canCancel, boolean canLeave,
                String completion, String myAttendance, boolean canConfirmAttendance,
                String attendanceDeadline, int attendedCount, MeetingPlaceView place) {
        /**
         * place: 확정한 장소·식당의 카카오 장소 참조(#470, #484). 상세에서만 채운다(목록은 null). 옛 밥약은 null.
         * 카카오 이름·좌표는 없다. 화면이 참조로 다시 찾는다.
         */
        View withPlace(MeetingPlaceView place) {
            return new View(id, participants, location, time, restaurant, isCompleted, restaurantType, type, detailPath,
                    status, canCancel, canLeave, completion, myAttendance, canConfirmAttendance,
                    attendanceDeadline, attendedCount, place);
        }
    }
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX");

    /** 참석 기록을 붙인 참여자 목록과 완료 상태. */
    private record Attendance(List<Person> people, String completion, String mine, boolean canConfirm,
                              String deadline, int count) {
        static Attendance of(List<Person> people, Map<Long, Boolean> records, long viewer,
                             boolean cancelled, LocalDateTime meetingAt, LocalDateTime now) {
            boolean started = !now.isBefore(meetingAt);
            var ids = people.stream().map(Person::userId).toList();
            int count = AttendancePolicy.attendedCount(records, ids);
            var shown = started
                    ? people.stream().map(p -> p.withAttended(Boolean.TRUE.equals(records.get(p.userId())))).toList()
                    : people;
            Boolean mine = records.get(viewer);
            return new Attendance(shown,
                    AttendancePolicy.completion(cancelled, meetingAt, now, count).name(),
                    mine == null ? null : (mine ? "ATTENDED" : "ABSENT"),
                    AttendancePolicy.windowOpen(cancelled, meetingAt, now),
                    AttendancePolicy.deadline(meetingAt).atZone(SEOUL).format(ISO), count);
        }
    }
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("M월 d일 HH:mm");
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    record InvitationResult(LocalDateTime meetingAt, String location, String restaurant) {}

    /** 이미 다른 값으로 확정된 경우. 저장된 값을 담아 Socket이 그 값으로 진행할 수 있게 한다. */
    static class AlreadyConfirmed extends RuntimeException {
        final String message;
        final Object stored;
        AlreadyConfirmed(String message, Object stored) { super(message); this.message = message; this.stored = stored; }
    }
    /** 409 로 돌려주는 저장된 값. 참조는 저장된 것이 있을 때만(#484). */
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    record StoredRestaurant(String restaurant, PlaceRef restaurantRef) {}
    @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
    record StoredInvitationResult(String meetingAt, String location, String restaurant,
                                  PlaceRef locationRef, PlaceRef restaurantRef) {}
    /**
     * 결과와 함께 오는 장소 참조(#484). 모두 선택 값이다. legacy 는 옛 Socket 의 restaurantPlace 로
     * 카카오 ID·장소 페이지만 쓴다(좌표·주소는 받지 않는다).
     */
    public record Places(PlaceRef location, PlaceRef restaurant, RestaurantPlace legacy) {
        static final Places NONE = new Places(null, null, null);
    }

    @Transactional
    public void record(long id, String restaurant, Places place) {
        // 공고 행을 잠근 뒤 상태를 본다. 대기실 나가기(RoomLeaveService)가 마지막 참여자를 빼고 공고를 다시 OPEN으로
        // 돌린 직후에 늦은 결과가 오면, 모집 중인 공고에 확정 결과가 붙는다. 그래서 OPEN이면 409(본문 data 없음)를 준다.
        var post = posts.findForUpdate(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "공고를 찾을 수 없습니다."));
        // 취소(CANCELED)와 늦은 결과가 겹쳐도 취소된 공고에 약속을 붙이지 않는다
        if (post.getStatus() == com.example.timetoeat.domain.post.domain.Status.OPEN
                || post.getStatus() == com.example.timetoeat.domain.post.domain.Status.CANCELED)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "대기실이 없는 공고입니다.");
        meetings.record(id, restaurant);
        var row = meetings.findById(id).orElseThrow();
        if (row.isCancelled()) // 취소된 약속은 늦게 온 결과로 다시 살아나지 않는다(#331)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "취소된 밥약입니다.");
        var stored = row.getRestaurant();
        if (!stored.equals(restaurant))
            throw new AlreadyConfirmed("이미 다른 식당으로 확정된 공고입니다.",
                    new StoredRestaurant(stored, storedRef(PLACE_ANNOUNCEMENT, id, false)));
        savePlace(PLACE_ANNOUNCEMENT, id, place);
        events.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingConfirmed(com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind.ANNOUNCEMENT, id)); // F25: 커밋 뒤 확정 알림
    }
    /** 개별 초대 결과 저장. 같은 값 재전송은 성공, 다른 값은 409, 수락 안 된 초대는 409, 없는 초대는 404. */
    @Transactional
    public void recordInvitation(long id, java.time.OffsetDateTime meetingAt, String location, String restaurant,
                                 Places place) {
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
        if (stored.isCancelled()) // 취소된 약속은 늦게 온 결과로 다시 살아나지 않는다(#331)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "취소된 밥약입니다.");
        if (!stored.getMeetingAt().equals(local) || !stored.getLocation().equals(location)
                || !stored.getRestaurant().equals(restaurant))
            throw new AlreadyConfirmed("이미 다른 결과로 확정된 초대입니다.", new StoredInvitationResult(
                    stored.getMeetingAt().atZone(SEOUL).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")), stored.getLocation(), stored.getRestaurant(),
                    storedRef(PLACE_INVITATION, id, true), storedRef(PLACE_INVITATION, id, false)));
        savePlace(PLACE_INVITATION, id, place);
        events.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingConfirmed(com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind.INVITATION, id)); // F25: 커밋 뒤 확정 알림
    }

    /**
     * 그룹 초대 결과 저장(#399). 1:1 과 같은 규칙: 같은 값 재전송은 성공, 다른 값은 409(저장된 값),
     * 확정된 그룹이 아니거나 남은 수락자가 없으면 409(본문 data 없음), 없는 그룹은 404.
     * 그룹 행을 잠가 나가기·해산과 직렬화한다.
     */
    @Transactional
    public void recordInvitationGroup(long groupId, java.time.OffsetDateTime meetingAt, String location, String restaurant,
                                      Places place) {
        var group = groups.lock(groupId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "초대를 찾을 수 없습니다."));
        if (!group.confirmed() || groups.roster(group).size() < 2)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "대기실이 없는 그룹 초대입니다.");
        var local = meetingAt.atZoneSameInstant(SEOUL).toLocalDateTime().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var stored = groups.recordResult(groupId, local, location, restaurant);
        // 취소된 그룹 밥약에 같은 결과가 다시 와도 확정 알림을 다시 내지 않는다(#441, 1:1·공고와 같은 409)
        if (stored.cancelled()) throw new ResponseStatusException(HttpStatus.CONFLICT, "취소된 밥약입니다.");
        if (!stored.meetingAt().equals(local) || !stored.location().equals(location) || !stored.restaurant().equals(restaurant))
            throw new AlreadyConfirmed("이미 다른 결과로 확정된 초대입니다.", new StoredInvitationResult(
                    stored.meetingAt().atZone(SEOUL).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")), stored.location(), stored.restaurant(),
                    storedRef(PLACE_GROUP, groupId, true), storedRef(PLACE_GROUP, groupId, false)));
        savePlace(PLACE_GROUP, groupId, place);
        events.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingConfirmed(com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind.INVITATION_GROUP, groupId)); // F25
    }

    /**
     * 같은 결과로 저장이 끝난 뒤에만 부른다. 처음 온 값만 남고, 이상한 값은 버린다(#470).
     * 카카오 이름·주소·좌표는 넣지 않는다. 장소 참조와 식당의 카카오 ID·장소 페이지만(#484).
     */
    private void savePlace(String kind, long id, Places place) {
        if (places == null || place == null) return;
        var location = PlaceRef.sanitize(place.location()).orElse(null);
        var restaurant = PlaceRef.sanitize(place.restaurant()).orElse(null);
        String placeId = restaurant != null ? restaurant.placeId() : null;
        String placeUrl = restaurant != null ? restaurant.placeUrl() : null;
        if (placeId == null && place.legacy() != null) {
            // 옛 Socket: ID·장소 페이지를 같은 규칙으로 고친다(검색어가 없어 참조는 만들지 않는다)
            var legacy = PlaceRef.sanitize(new PlaceRef(place.legacy().placeId(), place.legacy().placeUrl(),
                    "_", null, null, null, null)).orElse(null);
            if (legacy != null) { placeId = legacy.placeId(); placeUrl = legacy.placeUrl(); }
        }
        if (placeId == null && location == null && restaurant == null) return;
        places.record(kind, id, placeId, placeUrl,
                location == null ? null : location.toJson(), restaurant == null ? null : restaurant.toJson());
    }

    /** 409 에 실을 저장된 참조 */
    private PlaceRef storedRef(String kind, long id, boolean location) {
        if (places == null) return null;
        return places.findById(new MeetingPlace.Key(kind, id))
                .map(r -> PlaceRef.fromJson(location ? r.getLocationRef() : r.getRestaurantRef()))
                .orElse(null);
    }

    private Optional<View> withPlace(String kind, Optional<View> view) {
        if (places == null) return view;
        return view.map(v -> v.withPlace(places.findById(new MeetingPlace.Key(kind, v.id()))
                .map(MeetingPlaceView::of).orElse(null)));
    }

    @Transactional(readOnly=true)
    public Optional<View> invitationGroupDetail(Long viewer, long groupId) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return withPlace(PLACE_GROUP, groupRows(viewer, groupId).stream().map(Map.Entry::getValue).findFirst());
    }

    private List<Map.Entry<LocalDateTime, View>> groupRows(long viewer, Long groupId) {
        // 그룹 수와 상관없이 쿼리 4개: 그룹·결과, 참석 기록, 명단, 회원(Q-2)
        var out = new ArrayList<Map.Entry<LocalDateTime, View>>();
        var rows = groups.visibleMeetings(viewer, groupId);
        if (rows.isEmpty()) return out;
        var ids = rows.stream().map(r -> r.group().id()).toList();
        var records = attendance.records(MeetingAttendanceService.INVITATION_GROUP, ids);
        var rosters = groups.rosters(rows.stream().map(GroupInvitationStore.Meeting::group).toList());
        var byId = new HashMap<Long, MemberEntity>();
        for (MemberEntity m : members.findAllById(rosters.values().stream().flatMap(List::stream).distinct().toList()))
            byId.put(m.getId(), m);
        var now = LocalDateTime.now(clock);
        for (var row : rows) {
            var group = row.group();
            var result = row.result();
            long id = group.id();
            // 보낸 사람 먼저, 나머지는 회원 id 순. 탈퇴 등으로 없는 회원은 뺀다
            var people = rosters.get(id).stream().distinct().map(byId::get).filter(Objects::nonNull)
                    .sorted(Comparator.<MemberEntity>comparingInt(m -> m.getId() == group.inviterId() ? 0 : 1)
                            .thenComparing(MemberEntity::getId))
                    .map(Person::new).toList();
            boolean cancelled = result.cancelled();
            boolean open = !cancelled && result.meetingAt().isAfter(now);
            var a = Attendance.of(people, records.getOrDefault(id, Map.of()), viewer, cancelled, result.meetingAt(), now);
            // 취소는 보낸 사람, 빠지기는 수락한 친구(#441, 공고 밥약과 같은 나눔)
            boolean inviter = group.inviterId() == viewer;
            out.add(Map.entry(result.meetingAt(), new View(id, a.people(), result.location(),
                    result.meetingAt().format(TIME), result.restaurant(),
                    result.meetingAt().isBefore(now) || cancelled, "",
                    "INVITATION_GROUP", "/meetings/invitation-groups/" + id,
                    cancelled ? "CANCELLED" : "CONFIRMED", open && inviter, open && !inviter,
                    a.completion(), a.mine(), a.canConfirm(), a.deadline(), a.count(), null)));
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

    /**
     * 내 밥약 수. 목록({@link #all})과 같은 값으로 센다(#428).
     * done: 함께 먹은 밥약 = 완료(참석 확인 2명 이상)이고 내가 참석했다고 남긴 약속. 취소·미확인·완료 안 된 약속은 빠진다.
     * planned: 아직 시각이 안 된, 취소되지 않은 약속.
     */
    public record Counts(int done, int planned) {}

    @Transactional(readOnly=true)
    public Counts counts(Long viewer) {
        int done = 0, planned = 0;
        for (View v : all(viewer)) {
            if (!v.isCompleted()) planned++;
            else if (AttendancePolicy.Completion.COMPLETED.name().equals(v.completion()) && "ATTENDED".equals(v.myAttendance())) done++;
        }
        return new Counts(done, planned);
    }

    @Transactional(readOnly=true)
    public Optional<View> invitationDetail(Long viewer, long id) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return withPlace(PLACE_INVITATION, invitationRows(viewer, id).stream().map(Map.Entry::getValue).findFirst());
    }

    private List<Map.Entry<LocalDateTime, View>> invitationRows(long viewer, Long id) {
        var rows = invitationResults.visible(viewer, id);
        var records = attendance.records(MeetingAttendanceService.INVITATION,
                rows.stream().map(ConfirmedInvitationMeeting::getInvitationId).toList());
        var now = LocalDateTime.now(clock);
        return rows.stream().map(row -> {
            var i = row.getInvitation();
            var people = List.of(new Person(i.getInviter()), new Person(i.getInvitee()));
            boolean past = row.getMeetingAt().isBefore(now);
            boolean open = !row.isCancelled() && row.getMeetingAt().isAfter(now);
            var a = Attendance.of(people, records.getOrDefault(row.getInvitationId(), Map.of()), viewer,
                    row.isCancelled(), row.getMeetingAt(), now);
            return Map.entry(row.getMeetingAt(), new View(row.getInvitationId(), a.people(), row.getLocation(),
                    row.getMeetingAt().format(TIME), row.getRestaurant(),
                    past || row.isCancelled(), "",
                    "INVITATION", "/meetings/invitations/" + row.getInvitationId(),
                    row.getStatus().name(), open, false,
                    a.completion(), a.mine(), a.canConfirm(), a.deadline(), a.count(), null));
        }).toList();
    }

    /** 공고 밥약. id가 있으면 그 공고만(상세). */
    @Transactional(readOnly=true)
    public List<View> list(Long viewer, Long id) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var views = announcementRows(viewer, id).stream().map(Map.Entry::getValue).toList();
        // 상세(id 있음)에만 식당 위치를 붙인다. 목록은 쿼리를 늘리지 않는다(#470)
        if (id == null) return views;
        return views.stream().map(v -> withPlace(PLACE_ANNOUNCEMENT, Optional.of(v)).orElseThrow()).toList();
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
        var ids = rows.stream().map(ConfirmedMeeting::getPostId).toList();
        for (var a : participants.findMembersByPost(ids))
            people.get(a.getPost().getId()).add(new Person(a.getMember()));
        var records = attendance.records(MeetingAttendanceService.ANNOUNCEMENT, ids);
        var now = LocalDateTime.now(clock);
        return rows.stream().map(row -> {
            var post = row.getPost();
            boolean past = post.getMeetingAt().isBefore(now);
            boolean open = !row.isCancelled() && post.getMeetingAt().isAfter(now);
            boolean owner = post.getMember().getId().equals(viewer);
            var a = Attendance.of(List.copyOf(people.get(row.getPostId())), records.getOrDefault(row.getPostId(), Map.of()),
                    viewer, row.isCancelled(), post.getMeetingAt(), now);
            return Map.entry(post.getMeetingAt(), new View(row.getPostId(), a.people(),
                post.getLocation(), post.getMeetingAt().format(TIME), row.getRestaurant(),
                past || row.isCancelled(), "",
                "ANNOUNCEMENT", "/meetings/" + row.getPostId(),
                row.getStatus().name(), open && owner, open && !owner,
                a.completion(), a.mine(), a.canConfirm(), a.deadline(), a.count(), null));
        }).toList();
    }
}
