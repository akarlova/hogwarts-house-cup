package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.Activity;
import com.akarlova.hogwartshousecup.entity.ActivityStatus;
import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.CompetitionStatus;
import com.akarlova.hogwartshousecup.entity.House;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.entity.PointTransaction;
import com.akarlova.hogwartshousecup.entity.PointTransactionType;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import com.akarlova.hogwartshousecup.repository.ActivityRepository;
import com.akarlova.hogwartshousecup.repository.CompetitionRepository;
import com.akarlova.hogwartshousecup.repository.HouseRepository;
import com.akarlova.hogwartshousecup.repository.PointTransactionRepository;
import com.akarlova.hogwartshousecup.repository.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.FORBIDDEN;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;

@Service
@Validated
@Transactional(readOnly = true)
public class ActivityService {

    public record Details(@NotBlank @Size(max = 120) String name, @Size(max = 2000) String description,
                          @Positive int maxPointsPerHouse) {
    }

    public record Summary(long id, long competitionId, String name, String description, int maxPointsPerHouse,
                          ActivityStatus status, boolean tieBreaker) {
    }

    public record View(Summary activity, Set<Long> houseIds, Set<Long> professorIds) {
    }

    public record Detail(View entry, List<String> professorNames) {
    }

    public record Result(long houseId, int points) {
    }

    private final CompetitionAccess access;
    private final CompetitionRepository competitions;
    private final ActivityRepository activities;
    private final HouseRepository houses;
    private final UserRepository users;
    private final PointTransactionRepository points;
    private final CompetitionScores scores;
    private final CompetitionJournal journal;

    ActivityService(CompetitionAccess access, CompetitionRepository competitions, ActivityRepository activities,
                    HouseRepository houses, UserRepository users, PointTransactionRepository points,
                    CompetitionScores scores, CompetitionJournal journal) {
        this.access = access;
        this.competitions = competitions;
        this.activities = activities;
        this.houses = houses;
        this.users = users;
        this.points = points;
        this.scores = scores;
        this.journal = journal;
    }

    @Transactional
    public View create(long actorId, long competitionId, @NotNull @Valid Details details,
                       List<@NotNull Long> houseIds, List<@NotNull Long> professorIds) {
        Competition competition = access.lock(competitionId);
        User actor = access.headmaster(actorId);
        if (!competition.getStatus().allowsOrdinaryActivityCreation()) {
            throw new ServiceException(CONFLICT, "Ordinary activities can only be created before or during scoring");
        }
        Set<House> participants = houseIds == null ? new HashSet<>(houses.findAll()) : participants(houseIds);
        if (houseIds == null && participants.size() != HouseCode.values().length) {
            throw new ServiceException(CONFLICT, "Four canonical houses are required for default participation");
        }
        View created = view(activities.save(new Activity(competition, details.name(), details.description(),
                details.maxPointsPerHouse(), participants, professors(professorIds))));
        if (competition.getStatus() == CompetitionStatus.IN_PROGRESS) {
            journal.audit(competition, null, actor, "ACTIVITY_CREATED", null,
                    Map.of("activityId", created.activity().id(), "houseIds", created.houseIds(),
                            "professorIds", created.professorIds(), "maxPointsPerHouse", details.maxPointsPerHouse()));
        }
        return created;
    }

    public View read(long actorId, long competitionId, long activityId) {
        access.approved(actorId);
        return view(activity(competitionId, activityId));
    }

    public Detail readDetail(long actorId, long competitionId, long activityId) {
        access.approved(actorId);
        Activity activity = activity(competitionId, activityId);
        return new Detail(view(activity), activity.getProfessors().stream().map(User::getUsername).sorted().toList());
    }

    public List<Summary> list(long actorId, long competitionId) {
        access.approved(actorId);
        if (!competitions.existsById(competitionId)) {
            throw new ServiceException(NOT_FOUND, "Competition not found");
        }
        return activities.findAllByCompetitionIdOrderById(competitionId).stream().map(ActivityService::summary).toList();
    }

    @Transactional
    public View update(long actorId, long competitionId, long activityId, @NotNull @Valid Details details) {
        Competition competition = access.lock(competitionId);
        access.headmaster(actorId);
        requireCompetition(competition, CompetitionStatus.CREATED);
        Activity activity = activity(competitionId, activityId);
        requireActivity(activity, ActivityStatus.PENDING);
        activity.updateDetails(details.name(), details.description(), details.maxPointsPerHouse());
        return view(activity);
    }

    @Transactional
    public void delete(long actorId, long competitionId, long activityId) {
        Competition competition = access.lock(competitionId);
        User actor = access.headmaster(actorId);
        Activity activity = activity(competitionId, activityId);
        requireCompetition(competition, activity.isTieBreaker() ? CompetitionStatus.IN_PROGRESS : CompetitionStatus.CREATED);
        requireActivity(activity, ActivityStatus.PENDING);
        if (points.existsByActivityId(activityId)) {
            throw new ServiceException(CONFLICT, "An activity with scoring history cannot be deleted");
        }
        if (activity.isTieBreaker()) {
            journal.audit(competition, null, actor, "TIE_BREAKER_DELETED",
                    Map.of("activityId", activityId, "status", activity.getStatus()), null);
        }
        activities.delete(activity);
    }

    @Transactional
    public View assignHouses(long actorId, long competitionId, long activityId, @NotNull List<@NotNull Long> houseIds) {
        Competition competition = access.lock(competitionId);
        access.headmaster(actorId);
        requireCompetition(competition, CompetitionStatus.CREATED);
        Activity activity = activity(competitionId, activityId);
        requireActivity(activity, ActivityStatus.PENDING);
        activity.replaceParticipatingHouses(participants(houseIds));
        return view(activity);
    }

    @Transactional
    public View assignProfessors(long actorId, long competitionId, long activityId,
                                 @NotNull List<@NotNull Long> professorIds) {
        Competition competition = access.lock(competitionId);
        User actor = access.headmaster(actorId);
        if (competition.getStatus() != CompetitionStatus.CREATED
                && competition.getStatus() != CompetitionStatus.IN_PROGRESS) {
            throw new ServiceException(CONFLICT, "Professor assignments are frozen");
        }
        Activity activity = activity(competitionId, activityId);
        if (activity.getStatus() == ActivityStatus.COMPLETED) {
            throw new ServiceException(CONFLICT, "A completed activity cannot be reassigned");
        }
        View previous = view(activity);
        activity.replaceAssignedProfessors(professors(professorIds));
        View updated = view(activity);
        if (competition.getStatus() == CompetitionStatus.IN_PROGRESS
                && !previous.professorIds().equals(updated.professorIds())) {
            journal.audit(competition, null, actor, "PROFESSORS_REASSIGNED",
                    Map.of("activityId", activityId, "professorIds", previous.professorIds()),
                    Map.of("activityId", activityId, "professorIds", updated.professorIds()));
        }
        return updated;
    }

    @Transactional
    public View createTieBreaker(long actorId, long competitionId, @NotNull @Valid Details details,
                                 List<@NotNull Long> professorIds) {
        Competition competition = access.lock(competitionId);
        User actor = access.approved(actorId);
        requireCompetition(competition, CompetitionStatus.IN_PROGRESS);
        if (activities.existsByCompetitionIdAndTieBreakerTrueAndStatusNot(competitionId, ActivityStatus.COMPLETED)) {
            throw new ServiceException(CONFLICT, "An unfinished tie-breaker already exists");
        }
        if (actor.getRole() == UserRole.PROFESSOR && professorIds != null && !professorIds.isEmpty()) {
            throw new ServiceException(FORBIDDEN, "Only the headmaster can choose responsible professors");
        }
        points.flush();
        Map<HouseCode, Long> totals = scores.totals(competitionId);
        long maximum = Collections.max(totals.values());
        Set<House> leaders = houses.findAll().stream().filter(house -> totals.get(house.getCode()) == maximum)
                .collect(Collectors.toSet());
        if (leaders.size() < 2) {
            throw new ServiceException(CONFLICT, "At least two leading houses must be tied");
        }
        Set<User> assigned = actor.getRole() == UserRole.PROFESSOR ? Set.of(actor) : professors(professorIds);
        Activity tieBreaker = activities.save(new Activity(competition, details.name(), details.description(),
                details.maxPointsPerHouse(), leaders, assigned, true));
        View created = view(tieBreaker);
        journal.audit(competition, null, actor, "TIE_BREAKER_CREATED", null,
                Map.of("activityId", tieBreaker.getId(), "houseIds", created.houseIds(), "professorIds", created.professorIds()));
        return created;
    }

    @Transactional
    public View start(long actorId, long competitionId, long activityId) {
        Competition competition = access.lock(competitionId);
        User actor = access.approved(actorId);
        requireCompetition(competition, CompetitionStatus.IN_PROGRESS);
        Activity activity = activity(competitionId, activityId);
        requireActivity(activity, ActivityStatus.PENDING);
        activity.start();
        activities.flush();
        journal.audit(competition, null, actor, "ACTIVITY_STARTED",
                Map.of("activityId", activityId, "status", ActivityStatus.PENDING),
                Map.of("activityId", activityId, "status", activity.getStatus()));
        journal.activityEvent(activity, "ACTIVITY_STARTED");
        return view(activity);
    }

    @Transactional
    public View submit(long actorId, long competitionId, long activityId,
                       @NotEmpty List<@NotNull Result> results, @Size(max = 1000) String comment) {
        Competition competition = access.lock(competitionId);
        User actor = access.approved(actorId);
        requireCompetition(competition, CompetitionStatus.IN_PROGRESS);
        Activity activity = activity(competitionId, activityId);
        requireActivity(activity, ActivityStatus.IN_PROGRESS);
        Map<Long, Integer> submitted = new HashMap<>();
        for (Result result : results) {
            if (result.points() < 0 || result.points() > activity.getMaxPointsPerHouse()) {
                throw new ServiceException(INVALID_INPUT, "A score is outside the activity limit");
            }
            if (submitted.putIfAbsent(result.houseId(), result.points()) != null) {
                throw new ServiceException(INVALID_INPUT, "A house occurs more than once");
            }
        }
        if (!view(activity).houseIds().equals(submitted.keySet())) {
            throw new ServiceException(INVALID_INPUT, "Results must exactly match the participating houses");
        }
        List<PointTransaction> saved = points.saveAll(activity.getHouses().stream()
                .sorted(Comparator.comparing(House::getCode))
                .map(house -> new PointTransaction(competition, activity, house, actor, submitted.get(house.getId()),
                        PointTransactionType.ACTIVITY_SCORE, comment)).toList());
        activity.complete();
        points.flush();
        Map<HouseCode, Long> totals = scores.totals(competitionId);
        for (PointTransaction point : saved) {
            Map<String, Object> snapshot = new HashMap<>();
            snapshot.put("activityId", activityId);
            snapshot.put("houseId", point.getHouse().getId());
            snapshot.put("authorId", actor.getId());
            snapshot.put("type", point.getType());
            snapshot.put("deltaPoints", point.getDeltaPoints());
            snapshot.put("comment", comment);
            journal.audit(competition, point.getId(), actor, "ACTIVITY_SCORE_RECORDED", null, snapshot);
            if (point.getDeltaPoints() != 0) {
                journal.scoreChanged(point, totals.get(point.getHouse().getCode()));
            }
        }
        journal.audit(competition, null, actor, "ACTIVITY_COMPLETED",
                Map.of("activityId", activityId, "status", ActivityStatus.IN_PROGRESS),
                Map.of("activityId", activityId, "status", ActivityStatus.COMPLETED));
        journal.activityEvent(activity, "ACTIVITY_COMPLETED");
        return view(activity);
    }

    private Activity activity(long competitionId, long activityId) {
        return activities.findByIdAndCompetitionId(activityId, competitionId)
                .orElseThrow(() -> new ServiceException(NOT_FOUND, "Activity not found in this competition"));
    }

    private Set<House> participants(List<Long> ids) {
        Set<Long> distinct = distinctIds(ids);
        List<House> selected = houses.findAllById(distinct);
        if (selected.isEmpty() || selected.size() != distinct.size()) {
            throw new ServiceException(INVALID_INPUT, "Select at least one known participating house");
        }
        return new HashSet<>(selected);
    }

    private Set<User> professors(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return Set.of();
        }
        Set<Long> distinct = distinctIds(ids);
        List<User> selected = users.findAllById(distinct);
        if (selected.size() != distinct.size() || selected.stream().anyMatch(
                user -> user.getRole() != UserRole.PROFESSOR || user.getStatus() != UserStatus.APPROVED)) {
            throw new ServiceException(INVALID_INPUT, "Assignments require approved professors");
        }
        return new HashSet<>(selected);
    }

    private static Set<Long> distinctIds(List<Long> ids) {
        Set<Long> distinct = new HashSet<>(ids);
        if (distinct.size() != ids.size()) {
            throw new ServiceException(INVALID_INPUT, "Duplicate IDs are not allowed");
        }
        return distinct;
    }

    private static void requireCompetition(Competition competition, CompetitionStatus expected) {
        if (competition.getStatus() != expected) {
            throw new ServiceException(CONFLICT, "The competition must be " + expected);
        }
    }

    private static void requireActivity(Activity activity, ActivityStatus expected) {
        if (activity.getStatus() != expected) {
            throw new ServiceException(CONFLICT, "The activity must be " + expected);
        }
    }

    private static Summary summary(Activity activity) {
        return new Summary(activity.getId(), activity.getCompetition().getId(), activity.getName(),
                activity.getDescription(), activity.getMaxPointsPerHouse(), activity.getStatus(), activity.isTieBreaker());
    }

    private static View view(Activity activity) {
        return new View(summary(activity),
                activity.getHouses().stream().map(House::getId).collect(Collectors.toUnmodifiableSet()),
                activity.getProfessors().stream().map(User::getId).collect(Collectors.toUnmodifiableSet()));
    }
}
