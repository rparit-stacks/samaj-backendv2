package com.rps.samaj.event;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rps.samaj.api.dto.EventDtos;
import com.rps.samaj.config.cache.RedisCacheConfig;
import com.rps.samaj.notification.PublicNotificationPublisher;
import com.rps.samaj.security.JwtAuthenticationFilter;
import com.rps.samaj.user.model.User;
import com.rps.samaj.user.model.UserProfile;
import com.rps.samaj.user.repository.UserProfileRepository;
import com.rps.samaj.user.repository.UserRepository;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class EventService {

    private static final Set<String> RSVP = Set.of("going", "interested", "not_going");
    private static final int MAX_PHOTOS = 5;
    private static final String KIND_PHOTO = "PHOTO";
    private static final String KIND_VIDEO = "VIDEO";

    private final EventEntityRepository eventRepository;
    private final EventRsvpRepository rsvpRepository;
    private final EventMediaRepository mediaRepository;
    private final UserRepository userRepository;
    private final UserProfileRepository profileRepository;
    private final ObjectMapper objectMapper;
    private final PublicNotificationPublisher notificationPublisher;

    public EventService(
            EventEntityRepository eventRepository,
            EventRsvpRepository rsvpRepository,
            EventMediaRepository mediaRepository,
            UserRepository userRepository,
            UserProfileRepository profileRepository,
            ObjectMapper objectMapper,
            PublicNotificationPublisher notificationPublisher
    ) {
        this.eventRepository = eventRepository;
        this.rsvpRepository = rsvpRepository;
        this.mediaRepository = mediaRepository;
        this.userRepository = userRepository;
        this.profileRepository = profileRepository;
        this.objectMapper = objectMapper;
        this.notificationPublisher = notificationPublisher;
    }

    @Transactional(readOnly = true)
    @Cacheable(
            cacheNames = RedisCacheConfig.Names.EVENTS_LIST,
            key = "(T(com.rps.samaj.security.JwtAuthenticationFilter).currentUserIdOrNull() == null ? 'anon' : T(com.rps.samaj.security.JwtAuthenticationFilter).currentUserIdOrNull().toString()).concat(':')"
                    + ".concat(#organizerId == null ? 'all' : #organizerId.toString()).concat(':')"
                    + ".concat(#type == null ? 'all' : #type).concat(':')"
                    + ".concat(#sort == null ? 'list' : #sort)"
    )
    public List<EventDtos.EventItemResponse> list(UUID organizerId, String type, String sort) {
        requireUser();
        UUID currentUserId = requireUserId();
        String t = type == null || type.isBlank() ? null : type.trim();
        List<EventEntity> rows = eventRepository.findFiltered(organizerId, t);
        sortEvents(rows, sort == null ? "list" : sort);
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> ids = rows.stream().map(EventEntity::getId).toList();
        Map<Long, CountHolder> counts = loadCounts(ids);
        Map<Long, String> myRsvp = loadMyRsvp(currentUserId, ids);
        Map<UUID, UserProfile> profiles = loadProfiles(rows);
        Map<Long, List<EventMedia>> media = loadMedia(ids);
        return rows.stream()
                .map(e -> toItem(e, counts.getOrDefault(e.getId(), emptyCounts()), myRsvp.get(e.getId()), profiles, media.get(e.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<EventDtos.EventItemResponse> listForAdmin(UUID organizerId, String type, String sort) {
        String t = type == null || type.isBlank() ? null : type.trim();
        List<EventEntity> rows = eventRepository.findFiltered(organizerId, t);
        sortEvents(rows, sort == null ? "list" : sort);
        if (rows.isEmpty()) {
            return List.of();
        }
        List<Long> ids = rows.stream().map(EventEntity::getId).toList();
        Map<Long, CountHolder> counts = loadCounts(ids);
        Map<UUID, UserProfile> profiles = loadProfiles(rows);
        Map<Long, List<EventMedia>> media = loadMedia(ids);
        return rows.stream()
                .map(e -> toItem(e, counts.getOrDefault(e.getId(), emptyCounts()), null, profiles, media.get(e.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = RedisCacheConfig.Names.EVENT_DETAIL,
            key = "(T(com.rps.samaj.security.JwtAuthenticationFilter).currentUserIdOrNull() == null ? 'anon' : T(com.rps.samaj.security.JwtAuthenticationFilter).currentUserIdOrNull().toString()).concat(':').concat(T(String).valueOf(#id))")
    public EventDtos.EventDetailResponse getDetail(long id) {
        requireUser();
        UUID uid = requireUserId();
        EventEntity e = eventRepository.findDetailedById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found"));
        CountHolder c = loadCounts(List.of(id)).getOrDefault(id, emptyCounts());
        String my = rsvpRepository.findByEvent_IdAndUser_Id(id, uid).map(EventRsvp::getStatus).orElse(null);
        Map<UUID, UserProfile> profiles = loadProfiles(List.of(e));
        List<EventRsvp> rsvps = rsvpRepository.findByEvent_Id(id);
        List<EventDtos.EventAttendeeResponse> goingAvatars = rsvps.stream()
                .filter(r -> "going".equals(r.getStatus()))
                .limit(24)
                .map(r -> toAttendee(r))
                .toList();
        boolean organizer = e.getOrganizer().getId().equals(uid);
        return toDetail(e, c, my, profiles, goingAvatars, organizer, loadMedia(List.of(id)).get(id), organizer || isAdminCaller());
    }

    @Transactional(readOnly = true)
    public EventDtos.EventDetailResponse getDetailForAdmin(long id) {
        EventEntity e = eventRepository.findDetailedById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found"));
        CountHolder c = loadCounts(List.of(id)).getOrDefault(id, emptyCounts());
        Map<UUID, UserProfile> profiles = loadProfiles(List.of(e));
        List<EventRsvp> rsvps = rsvpRepository.findByEvent_Id(id);
        List<EventDtos.EventAttendeeResponse> goingAvatars = rsvps.stream()
                .filter(r -> "going".equals(r.getStatus()))
                .limit(24)
                .map(this::toAttendee)
                .toList();
        return toDetail(e, c, null, profiles, goingAvatars, false, loadMedia(List.of(id)).get(id), true);
    }

    @Transactional
    @CacheEvict(cacheNames = {
            RedisCacheConfig.Names.EVENTS_LIST,
            RedisCacheConfig.Names.EVENT_DETAIL,
            RedisCacheConfig.Names.EVENT_ANALYTICS
    }, allEntries = true)
    public EventDtos.EventItemResponse create(EventDtos.EventCreateRequest body) {
        UUID organizerId = requireUserId();
        User organizer = userRepository.findById(organizerId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
        Instant now = Instant.now();
        EventEntity e = new EventEntity();
        e.setOrganizer(organizer);
        e.setTitle(body.title().trim());
        e.setType(body.type().trim().toLowerCase());
        e.setDate(body.date());
        e.setTime(trimToNull(body.time()));
        e.setLocation(body.location().trim());
        e.setDescription(trimToNull(body.description()));
        List<String> photos = body.photos() != null
                ? validatePhotos(body.photos())
                : validatePhotos(body.imageUrl() == null || body.imageUrl().isBlank() ? List.of() : List.of(body.imageUrl()));
        String video = validateVideo(body.videoUrl());
        e.setImageUrl(photos.isEmpty() ? null : photos.get(0));
        e.setScheduleJson(writeSchedule(body.schedule()));
        e.setCreatedAt(now);
        eventRepository.saveAndFlush(e);
        saveMedia(e.getId(), photos, video);
        notificationPublisher.onEventCreated(e.getId(), organizerId, e.getTitle());
        Map<UUID, UserProfile> profiles = loadProfiles(List.of(e));
        return toItem(e, emptyCounts(), null, profiles, loadMedia(List.of(e.getId())).get(e.getId()));
    }

    /** Edits an existing (published) event. Allowed for admins/moderators and for the event's organizer. RSVPs are untouched. */
    @Transactional
    @CacheEvict(cacheNames = {
            RedisCacheConfig.Names.EVENTS_LIST,
            RedisCacheConfig.Names.EVENT_DETAIL,
            RedisCacheConfig.Names.EVENT_ANALYTICS
    }, allEntries = true)
    public EventDtos.EventItemResponse update(long id, EventDtos.EventUpdateRequest body) {
        UUID uid = requireUserId();
        EventEntity e = eventRepository.findDetailedById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found"));
        if (!isAdminCaller() && !e.getOrganizer().getId().equals(uid)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the organizer or an admin can edit this event");
        }
        List<String> photos = body.photos() != null ? validatePhotos(body.photos()) : null;
        String video = body.photos() != null ? validateVideo(body.videoUrl()) : null;
        e.setTitle(body.title().trim());
        e.setType(body.type().trim().toLowerCase());
        e.setDate(body.date());
        e.setTime(trimToNull(body.time()));
        e.setLocation(body.location().trim());
        e.setDescription(trimToNull(body.description()));
        e.setScheduleJson(writeSchedule(body.schedule()));
        if (photos != null) {
            e.setImageUrl(photos.isEmpty() ? null : photos.get(0));
        }
        eventRepository.saveAndFlush(e);
        if (photos != null) {
            mediaRepository.deleteByEventId(id);
            mediaRepository.flush();
            saveMedia(id, photos, video);
        }
        CountHolder c = loadCounts(List.of(id)).getOrDefault(id, emptyCounts());
        Map<Long, String> my = loadMyRsvp(uid, List.of(id));
        Map<UUID, UserProfile> profiles = loadProfiles(List.of(e));
        return toItem(e, c, my.get(id), profiles, loadMedia(List.of(id)).get(id));
    }

    private void saveMedia(long eventId, List<String> photos, String video) {
        int order = 0;
        for (String u : photos) {
            mediaRepository.save(new EventMedia(eventId, KIND_PHOTO, u, order++));
        }
        if (video != null) {
            mediaRepository.save(new EventMedia(eventId, KIND_VIDEO, video, order));
        }
    }

    private static List<String> validatePhotos(List<String> raw) {
        List<String> out = new ArrayList<>();
        for (String r : raw) {
            String u = trimToNull(r);
            if (u == null) {
                continue;
            }
            out.add(requireMediaUrl(u, "Photo"));
        }
        if (out.size() > MAX_PHOTOS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "An event can have at most " + MAX_PHOTOS + " photos");
        }
        return out;
    }

    private static String validateVideo(String raw) {
        String u = trimToNull(raw);
        return u == null ? null : requireMediaUrl(u, "Video");
    }

    private static String requireMediaUrl(String u, String label) {
        if (u.length() > 2000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, label + " URL is too long");
        }
        try {
            URI uri = URI.create(u);
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
            String host = uri.getHost();
            boolean ok = host != null && ("https".equals(scheme)
                    || ("http".equals(scheme) && ("localhost".equals(host) || "127.0.0.1".equals(host))));
            if (!ok) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, label + " must be a valid https URL from the upload service");
        }
        return u;
    }

    private static boolean isAdminCaller() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a == null) {
            return false;
        }
        for (GrantedAuthority ga : a.getAuthorities()) {
            String n = ga.getAuthority();
            if ("ROLE_ADMIN".equals(n) || "ROLE_MODERATOR".equals(n)) {
                return true;
            }
        }
        return false;
    }

    private Map<Long, List<EventMedia>> loadMedia(List<Long> eventIds) {
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, List<EventMedia>> m = new HashMap<>();
        for (EventMedia x : mediaRepository.findByEventIdInOrderByEventIdAscSortOrderAscIdAsc(eventIds)) {
            m.computeIfAbsent(x.getEventId(), k -> new ArrayList<>()).add(x);
        }
        return m;
    }

    /** Ordered photo URLs; falls back to the legacy single image when no media rows exist. */
    private static List<String> photosOf(EventEntity e, List<EventMedia> media) {
        List<String> out = new ArrayList<>();
        if (media != null) {
            for (EventMedia x : media) {
                if (KIND_PHOTO.equals(x.getKind())) {
                    out.add(x.getUrl());
                }
            }
        }
        if (out.isEmpty() && (media == null || media.isEmpty()) && e.getImageUrl() != null && !e.getImageUrl().isBlank()) {
            out.add(e.getImageUrl());
        }
        return out;
    }

    private static String videoOf(List<EventMedia> media) {
        if (media == null) {
            return null;
        }
        for (EventMedia x : media) {
            if (KIND_VIDEO.equals(x.getKind())) {
                return x.getUrl();
            }
        }
        return null;
    }

    @Transactional
    @CacheEvict(cacheNames = {
            RedisCacheConfig.Names.EVENTS_LIST,
            RedisCacheConfig.Names.EVENT_DETAIL,
            RedisCacheConfig.Names.EVENT_ANALYTICS
    }, allEntries = true)
    public EventDtos.EventItemResponse rsvp(long eventId, EventDtos.EventRsvpRequest body) {
        UUID userId = requireUserId();
        EventEntity event = eventRepository.findById(eventId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found"));
        String st = normalizeRsvp(body.status());
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not found"));
        if (event.getOrganizer().getId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Organizer cannot RSVP to own event");
        }
        EventRsvp r = rsvpRepository.findByEvent_IdAndUser_Id(eventId, userId).orElse(null);
        if (r == null) {
            r = new EventRsvp(UUID.randomUUID(), event, user, st);
        } else {
            r.setStatus(st);
        }
        r.setDisplayName(trimToNull(body.displayName()));
        r.setPhotoUrl(trimToNull(body.photoUrl()));
        rsvpRepository.save(r);
        CountHolder c = loadCounts(List.of(eventId)).getOrDefault(eventId, emptyCounts());
        Map<UUID, UserProfile> profiles = loadProfiles(List.of(event));
        return toItem(event, c, st, profiles, loadMedia(List.of(eventId)).get(eventId));
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = RedisCacheConfig.Names.EVENT_ANALYTICS,
            key = "(T(com.rps.samaj.security.JwtAuthenticationFilter).currentUserIdOrNull() == null ? 'anon' : T(com.rps.samaj.security.JwtAuthenticationFilter).currentUserIdOrNull().toString()).concat(':').concat(T(String).valueOf(#eventId))")
    public EventDtos.EventAnalyticsResponse analyticsForOrganizer(long eventId) {
        UUID uid = requireUserId();
        EventEntity e = eventRepository.findDetailedById(eventId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found"));
        if (!e.getOrganizer().getId().equals(uid)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the organizer can view analytics");
        }
        return buildAnalytics(eventId);
    }

    @Transactional(readOnly = true)
    public EventDtos.EventAnalyticsResponse analyticsForAdmin(long eventId) {
        if (!eventRepository.existsById(eventId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found");
        }
        return buildAnalytics(eventId);
    }

    private EventDtos.EventAnalyticsResponse buildAnalytics(long eventId) {
        List<EventRsvp> rsvps = rsvpRepository.findByEvent_Id(eventId);
        List<EventDtos.EventAttendeeResponse> going = new ArrayList<>();
        List<EventDtos.EventAttendeeResponse> interested = new ArrayList<>();
        List<EventDtos.EventAttendeeResponse> notGoing = new ArrayList<>();
        for (EventRsvp r : rsvps) {
            EventDtos.EventAttendeeResponse a = toAttendee(r);
            switch (r.getStatus()) {
                case "going" -> going.add(a);
                case "interested" -> interested.add(a);
                case "not_going" -> notGoing.add(a);
                default -> {
                }
            }
        }
        return new EventDtos.EventAnalyticsResponse(
                eventId,
                going.size(),
                interested.size(),
                notGoing.size(),
                going,
                interested,
                notGoing
        );
    }

    private EventDtos.EventAttendeeResponse toAttendee(EventRsvp r) {
        User u = r.getUser();
        String name = r.getDisplayName();
        if (name == null || name.isBlank()) {
            name = null;
        }
        return new EventDtos.EventAttendeeResponse(
                u.getId().toString(),
                name,
                r.getPhotoUrl(),
                r.getStatus(),
                null,
                null
        );
    }

    private static void sortEvents(List<EventEntity> rows, String sort) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Comparator<EventEntity> byDateRole = (a, b) -> {
            boolean aUp = !a.getDate().isBefore(today);
            boolean bUp = !b.getDate().isBefore(today);
            if (aUp != bUp) {
                return aUp ? -1 : 1;
            }
            if (aUp) {
                return a.getDate().compareTo(b.getDate());
            }
            return b.getDate().compareTo(a.getDate());
        };
        if ("topic".equalsIgnoreCase(sort)) {
            rows.sort(Comparator.comparing(EventEntity::getType, String.CASE_INSENSITIVE_ORDER).thenComparing(byDateRole));
        } else {
            rows.sort(byDateRole.thenComparing(EventEntity::getId));
        }
    }

    private Map<Long, CountHolder> loadCounts(List<Long> eventIds) {
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, CountHolder> map = new HashMap<>();
        for (Long id : eventIds) {
            map.put(id, new CountHolder());
        }
        for (Object[] row : rsvpRepository.countGroupedByEventAndStatus(eventIds)) {
            Long eid = (Long) row[0];
            String status = (String) row[1];
            long n = ((Number) row[2]).longValue();
            CountHolder sc = map.computeIfAbsent(eid, x -> new CountHolder());
            switch (status) {
                case "going" -> sc.going += n;
                case "interested" -> sc.interested += n;
                case "not_going" -> sc.notGoing += n;
                default -> {
                }
            }
        }
        return map;
    }

    private Map<Long, String> loadMyRsvp(UUID userId, List<Long> eventIds) {
        if (eventIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> map = new HashMap<>();
        for (EventRsvp r : rsvpRepository.findByUser_IdAndEvent_IdIn(userId, eventIds)) {
            map.put(r.getEvent().getId(), r.getStatus());
        }
        return map;
    }

    private Map<UUID, UserProfile> loadProfiles(List<EventEntity> events) {
        Set<UUID> ids = events.stream().map(e -> e.getOrganizer().getId()).collect(Collectors.toSet());
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<UUID, UserProfile> m = new HashMap<>();
        for (UserProfile p : profileRepository.findByIdIn(ids)) {
            m.put(p.getId(), p);
        }
        return m;
    }

    private EventDtos.EventItemResponse toItem(
            EventEntity e,
            CountHolder c,
            String myRsvp,
            Map<UUID, UserProfile> profiles,
            List<EventMedia> media
    ) {
        List<String> photos = photosOf(e, media);
        return new EventDtos.EventItemResponse(
                e.getId(),
                e.getTitle(),
                e.getType(),
                e.getDate().toString(),
                e.getTime(),
                e.getLocation(),
                e.getDescription(),
                photos.isEmpty() ? e.getImageUrl() : photos.get(0),
                organizerOf(e, profiles),
                e.getScheduleJson(),
                c.going,
                c.interested,
                c.notGoing,
                myRsvp,
                e.getCreatedAt() != null ? e.getCreatedAt().toString() : null,
                photos,
                videoOf(media)
        );
    }

    private EventDtos.EventDetailResponse toDetail(
            EventEntity e,
            CountHolder c,
            String myRsvp,
            Map<UUID, UserProfile> profiles,
            List<EventDtos.EventAttendeeResponse> goingAvatars,
            boolean isOrganizer,
            List<EventMedia> media,
            boolean canEdit
    ) {
        List<String> photos = photosOf(e, media);
        return new EventDtos.EventDetailResponse(
                e.getId(),
                e.getTitle(),
                e.getType(),
                e.getDate().toString(),
                e.getTime(),
                e.getLocation(),
                e.getDescription(),
                photos.isEmpty() ? e.getImageUrl() : photos.get(0),
                organizerOf(e, profiles),
                e.getScheduleJson(),
                parseSchedule(e.getScheduleJson()),
                c.going,
                c.interested,
                c.notGoing,
                myRsvp,
                e.getCreatedAt() != null ? e.getCreatedAt().toString() : null,
                goingAvatars,
                isOrganizer,
                photos,
                videoOf(media),
                canEdit
        );
    }

    private EventDtos.EventOrganizerResponse organizerOf(EventEntity e, Map<UUID, UserProfile> profiles) {
        UUID oid = e.getOrganizer().getId();
        UserProfile p = profiles.get(oid);
        String name = p != null && p.getFullName() != null && !p.getFullName().isBlank()
                ? p.getFullName()
                : null;
        String photo = p != null ? p.getAvatarUrl() : null;
        return new EventDtos.EventOrganizerResponse(oid.toString(), name, photo);
    }

    private List<EventDtos.EventScheduleItem> parseSchedule(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    private String writeSchedule(List<EventDtos.EventScheduleItem> schedule) {
        if (schedule == null || schedule.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(schedule);
        } catch (JsonProcessingException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid schedule");
        }
    }

    private static String normalizeRsvp(String raw) {
        String s = raw == null ? "" : raw.trim().toLowerCase().replace('-', '_');
        if (!RSVP.contains(s)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid RSVP status");
        }
        return s;
    }

    private static String trimToNull(String s) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static void requireUser() {
        if (JwtAuthenticationFilter.currentUserIdOrNull() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }
    }

    private static UUID requireUserId() {
        UUID id = JwtAuthenticationFilter.currentUserIdOrNull();
        if (id == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Unauthorized");
        }
        return id;
    }

    private static CountHolder emptyCounts() {
        return new CountHolder();
    }

    private static final class CountHolder {
        long going;
        long interested;
        long notGoing;
    }
}
