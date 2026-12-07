package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.ActivityStatus;
import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.CompetitionStatus;
import com.akarlova.hogwartshousecup.entity.House;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.entity.PointTransaction;
import com.akarlova.hogwartshousecup.entity.PointTransactionType;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.repository.CompetitionRepository;
import com.akarlova.hogwartshousecup.repository.HouseRepository;
import com.akarlova.hogwartshousecup.repository.PointTransactionRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static com.akarlova.hogwartshousecup.entity.PointTransactionType.ACTIVITY_SCORE;
import static com.akarlova.hogwartshousecup.entity.PointTransactionType.HEADMASTER_BONUS;
import static com.akarlova.hogwartshousecup.entity.PointTransactionType.PENALTY;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;

@Service
@Validated
@Transactional(readOnly = true)
public class ScoringService {

    public record StandaloneRequest(long houseId, @NotNull PointTransactionType type, long signedPoints,
                                    @NotBlank @Size(max = 1000) String reason, @NotBlank String requestId) {
    }

    public record Receipt(long operationId, long houseId, PointTransactionType type, long signedPoints,
                          String reason, Instant acceptedAt, long resultingScore) {
    }

    public record StandaloneResult(Receipt originallyAccepted, boolean replayed) {
    }

    public record PointView(long id, long competitionId, Long activityId, String activityName, long houseId,
                            HouseCode houseCode, long authorId, String authorUsername, PointTransactionType type,
                            long deltaPoints, String comment, Instant createdAt, Instant updatedAt,
                            Long updatedById, String updatedByUsername) {
    }

    public record AuditEntry(long id, Long operationId, long actorId, String action, Instant occurredAt,
                             JsonNode beforeValues, JsonNode afterValues, String reason, String requestId) {
    }

    private final CompetitionAccess access;
    private final CompetitionRepository competitions;
    private final HouseRepository houses;
    private final PointTransactionRepository points;
    private final CompetitionScores scores;
    private final CompetitionJournal journal;

    ScoringService(CompetitionAccess access, CompetitionRepository competitions, HouseRepository houses,
                   PointTransactionRepository points, CompetitionScores scores, CompetitionJournal journal) {
        this.access = access;
        this.competitions = competitions;
        this.houses = houses;
        this.points = points;
        this.scores = scores;
        this.journal = journal;
    }

    @Transactional
    public StandaloneResult recordStandalone(long actorId, long competitionId, @NotNull @Valid StandaloneRequest input) {
        Competition competition = access.lock(competitionId);
        User actor = input.type() == HEADMASTER_BONUS ? access.headmaster(actorId) : access.approved(actorId);
        if (input.type() == ACTIVITY_SCORE) {
            throw new ServiceException(INVALID_INPUT, "Use activity result submission to record an activity score");
        }
        String reason = input.reason().strip();
        String requestId = input.requestId().strip();
        var accepted = journal.acceptedStandalone(competitionId, actorId, requestId);
        if (accepted.isPresent()) {
            Receipt original = accepted.get();
            if (original.type() != input.type() || original.houseId() != input.houseId()
                    || original.signedPoints() != input.signedPoints() || !original.reason().equals(reason)) {
                throw new ServiceException(CONFLICT, "The request ID was already accepted with different parameters");
            }
            return new StandaloneResult(original, true);
        }
        requireScoringState(competition, actor);
        requireStandaloneSign(input.type(), input.signedPoints());
        House house = findHouse(input.houseId());
        PointTransaction point = points.save(new PointTransaction(competition, null, house, actor,
                input.signedPoints(), input.type(), reason));
        long resultingScore = resultingScore(point);
        Receipt receipt = new Receipt(point.getId(), house.getId(), point.getType(), point.getDeltaPoints(), reason,
                point.getCreatedAt(), resultingScore);
        Map<String, Object> after = snapshot(point);
        after.put("receipt", receipt);
        journal.audit(competition, point.getId(), actor, "STANDALONE_SCORE_ACCEPTED", null, after, reason, requestId);
        journal.scoreChanged(point, resultingScore);
        return new StandaloneResult(receipt, false);
    }

    @Transactional
    public PointView correct(long actorId, long competitionId, long operationId, long signedPoints,
                             @NotBlank String reason) {
        Competition competition = access.lock(competitionId);
        User actor = access.headmaster(actorId);
        requireScoringState(competition, actor);
        PointTransaction point = findPoint(competitionId, operationId);
        if (point.getType() == ACTIVITY_SCORE) {
            requireCompletedActivity(point);
            if (signedPoints < 0 || signedPoints > point.getActivity().getMaxPointsPerHouse()) {
                throw new ServiceException(INVALID_INPUT, "The corrected score is outside the activity limit");
            }
        } else {
            requireStandaloneSign(point.getType(), signedPoints);
        }
        change(point, actor, signedPoints, reason.strip(), "POINT_CORRECTED");
        return view(point);
    }

    @Transactional
    public void cancel(long actorId, long competitionId, long operationId, @NotBlank String reason) {
        Competition competition = access.lock(competitionId);
        User actor = access.headmaster(actorId);
        requireScoringState(competition, actor);
        PointTransaction point = findPoint(competitionId, operationId);
        if (point.getType() == ACTIVITY_SCORE) {
            requireCompletedActivity(point);
            change(point, actor, 0, reason.strip(), "POINT_CANCELLED");
            return;
        }
        long delta = difference(0, point.getDeltaPoints());
        Map<String, Object> before = snapshot(point);
        points.delete(point);
        long resultingScore = resultingScore(point);
        journal.audit(competition, operationId, actor, "POINT_CANCELLED", before, null, reason.strip(), null);
        journal.scoreChanged(point, delta, resultingScore);
    }

    public Page<PointView> history(long actorId, long competitionId, Pageable pageable) {
        access.approved(actorId);
        requireCompetition(competitionId);
        return points.findAllByCompetitionId(competitionId, pageable).map(ScoringService::view);
    }

    public Page<PointView> houseHistory(long actorId, long competitionId, long houseId, Pageable pageable) {
        access.approved(actorId);
        requireCompetition(competitionId);
        findHouse(houseId);
        return points.findAllByCompetitionIdAndHouseId(competitionId, houseId, pageable).map(ScoringService::view);
    }

    public Page<AuditEntry> auditHistory(long actorId, long competitionId, Pageable pageable) {
        access.headmaster(actorId);
        requireCompetition(competitionId);
        if (pageable.isUnpaged()) {
            throw new ServiceException(INVALID_INPUT, "Audit history requires pagination");
        }
        return journal.auditHistory(competitionId, pageable);
    }

    private void change(PointTransaction point, User actor, long signedPoints, String reason, String action) {
        long delta = difference(signedPoints, point.getDeltaPoints());
        Map<String, Object> before = snapshot(point);
        point.recordCorrection(signedPoints, Instant.now(), actor);
        long resultingScore = resultingScore(point);
        journal.audit(point.getCompetition(), point.getId(), actor, action, before, snapshot(point), reason, null);
        if (delta != 0) {
            journal.scoreChanged(point, delta, resultingScore);
        }
    }

    private long resultingScore(PointTransaction point) {
        points.flush();
        return scores.totals(point.getCompetition().getId()).get(point.getHouse().getCode());
    }

    private static long difference(long next, long previous) {
        try {
            return Math.subtractExact(next, previous);
        } catch (ArithmeticException exception) {
            throw new ServiceException(CONFLICT, "Score change exceeds the supported event range");
        }
    }

    private static void requireScoringState(Competition competition, User actor) {
        CompetitionStatus status = competition.getStatus();
        if (status != CompetitionStatus.IN_PROGRESS
                && (status != CompetitionStatus.FINALIZING || actor.getRole() != UserRole.HEADMASTER)) {
            throw new ServiceException(CONFLICT, "Scoring changes are unavailable in this competition state");
        }
    }

    private static void requireStandaloneSign(PointTransactionType type, long signedPoints) {
        if (type == PENALTY ? signedPoints >= 0 : signedPoints <= 0) {
            throw new ServiceException(INVALID_INPUT, "Standalone points must have the sign required by the operation");
        }
    }

    private static void requireCompletedActivity(PointTransaction point) {
        if (point.getActivity().getStatus() != ActivityStatus.COMPLETED) {
            throw new ServiceException(CONFLICT, "The activity must be completed");
        }
    }

    private void requireCompetition(long competitionId) {
        if (!competitions.existsById(competitionId)) {
            throw new ServiceException(NOT_FOUND, "Competition not found");
        }
    }

    private House findHouse(long houseId) {
        return houses.findById(houseId).orElseThrow(() -> new ServiceException(NOT_FOUND, "House not found"));
    }

    private PointTransaction findPoint(long competitionId, long operationId) {
        return points.findByIdAndCompetitionId(operationId, competitionId)
                .orElseThrow(() -> new ServiceException(NOT_FOUND, "Point transaction not found in this competition"));
    }

    private static PointView view(PointTransaction point) {
        var activity = point.getActivity();
        User editor = point.getUpdatedBy();
        return new PointView(point.getId(), point.getCompetition().getId(), activity == null ? null : activity.getId(),
                activity == null ? null : activity.getName(), point.getHouse().getId(), point.getHouse().getCode(),
                point.getUser().getId(), point.getUser().getUsername(), point.getType(), point.getDeltaPoints(),
                point.getComment(), point.getCreatedAt(), point.getUpdatedAt(),
                editor == null ? null : editor.getId(), editor == null ? null : editor.getUsername());
    }

    private static Map<String, Object> snapshot(PointTransaction point) {
        Map<String, Object> data = new HashMap<>();
        data.put("competitionId", point.getCompetition().getId());
        data.put("activityId", point.getActivity() == null ? null : point.getActivity().getId());
        data.put("houseId", point.getHouse().getId());
        data.put("houseCode", point.getHouse().getCode());
        data.put("authorId", point.getUser().getId());
        data.put("type", point.getType());
        data.put("deltaPoints", point.getDeltaPoints());
        data.put("comment", point.getComment());
        data.put("createdAt", point.getCreatedAt());
        data.put("updatedAt", point.getUpdatedAt());
        data.put("updatedBy", point.getUpdatedBy() == null ? null : point.getUpdatedBy().getId());
        return data;
    }
}
