package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.repository.CompetitionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.akarlova.hogwartshousecup.entity.HouseCode.GRYFFINDOR;
import static com.akarlova.hogwartshousecup.entity.HouseCode.HUFFLEPUFF;
import static com.akarlova.hogwartshousecup.entity.HouseCode.RAVENCLAW;
import static com.akarlova.hogwartshousecup.entity.HouseCode.SLYTHERIN;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;

@Service
public class PublishedResults {

    public enum ResultType {
        SINGLE_WINNER,
        SHARED_WIN,
        ALL_HOUSES_WIN
    }

    public record Outcome(ResultType type, Map<HouseCode, Long> scores, List<HouseCode> winners) {
    }

    public enum CeremonyLanguage { EN, RU }

    public record Revision(long competitionId, long revision, Instant publishedAt, Outcome outcome,
                           CeremonyLanguage ceremonyLanguage) {
    }

    public record HouseStatistics(HouseCode house, long gamesPlayed, long houseCups, BigInteger totalPoints) {
    }

    private final JdbcTemplate jdbc;
    private final CompetitionAccess access;
    private final CompetitionRepository competitions;

    PublishedResults(JdbcTemplate jdbc, CompetitionAccess access, CompetitionRepository competitions) {
        this.jdbc = jdbc;
        this.access = access;
        this.competitions = competitions;
    }

    @Transactional(readOnly = true)
    public Revision read(long actorId, long competitionId, Long revision) {
        access.approved(actorId);
        return (revision == null ? latest(competitionId) : find(competitionId, revision))
                .orElseThrow(() -> new ServiceException(NOT_FOUND, "Published result not found"));
    }

    @Transactional(readOnly = true)
    public List<Revision> readHistory(long actorId, long competitionId, Long beforeRevision, int limit) {
        access.approved(actorId);
        if (!competitions.existsById(competitionId)) {
            throw new ServiceException(NOT_FOUND, "Competition not found");
        }
        return history(competitionId, beforeRevision, limit);
    }

    @Transactional(readOnly = true)
    public List<HouseStatistics> houseStatistics(long actorId) {
        access.approved(actorId);
        return publicHouseStatistics();
    }

    @Transactional(readOnly = true)
    public List<HouseStatistics> publicHouseStatistics() {
        return jdbc.query("""
                WITH latest AS (
                    SELECT r.*, greatest(gryffindor_score, slytherin_score, ravenclaw_score, hufflepuff_score) AS maximum
                    FROM competitions c JOIN competition_result_revisions r
                    ON r.competition_id = c.id AND r.revision = c.latest_published_revision
                ), scores AS (
                    SELECT h.code, points, maximum
                    FROM latest CROSS JOIN LATERAL (VALUES
                        ('GRYFFINDOR', gryffindor_score), ('SLYTHERIN', slytherin_score),
                        ('RAVENCLAW', ravenclaw_score), ('HUFFLEPUFF', hufflepuff_score)
                    ) AS h(code, points)
                )
                SELECT h.code, count(s.points) AS games, count(*) FILTER (WHERE s.points = s.maximum) AS cups,
                       coalesce(sum(s.points), 0) AS total
                FROM houses h LEFT JOIN scores s ON s.code = h.code
                GROUP BY h.code ORDER BY h.code
                """, (row, index) -> new HouseStatistics(HouseCode.valueOf(row.getString("code")),
                row.getLong("games"), row.getLong("cups"), row.getBigDecimal("total").toBigIntegerExact()));
    }

    @Transactional(readOnly = true)
    public Optional<Revision> latest(long competitionId) {
        return jdbc.query("""
                SELECT r.* FROM competition_result_revisions r
                JOIN competitions c ON c.id = r.competition_id AND c.latest_published_revision = r.revision
                WHERE r.competition_id = ?
                """, PublishedResults::row, competitionId).stream().findFirst();
    }

    @Transactional(readOnly = true)
    public Optional<Revision> find(long competitionId, long revision) {
        if (revision <= 0) {
            throw new ServiceException(INVALID_INPUT, "The revision must be positive");
        }
        return jdbc.query("""
                SELECT * FROM competition_result_revisions WHERE competition_id = ? AND revision = ?
                """, PublishedResults::row, competitionId, revision).stream().findFirst();
    }

    @Transactional(readOnly = true)
    public List<Revision> history(long competitionId, Long beforeRevision, int limit) {
        if (limit < 1 || limit > 100 || (beforeRevision != null && beforeRevision <= 0)) {
            throw new ServiceException(INVALID_INPUT, "Use a positive revision cursor and a limit from 1 to 100");
        }
        return jdbc.query("""
                SELECT * FROM competition_result_revisions
                WHERE competition_id = ? AND (CAST(? AS bigint) IS NULL OR revision < ?)
                ORDER BY revision DESC LIMIT ?
                """, PublishedResults::row, competitionId, beforeRevision, beforeRevision, limit);
    }

    void insert(Revision revision, long actorId) {
        Map<HouseCode, Long> scores = revision.outcome().scores();
        jdbc.update("""
                INSERT INTO competition_result_revisions
                    (competition_id, revision, published_at, published_by, result_type,
                     gryffindor_score, slytherin_score, ravenclaw_score, hufflepuff_score, ceremony_language)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, revision.competitionId(), revision.revision(), revision.publishedAt().atOffset(ZoneOffset.UTC),
                actorId, revision.outcome().type().name(), scores.get(GRYFFINDOR), scores.get(SLYTHERIN),
                scores.get(RAVENCLAW), scores.get(HUFFLEPUFF),
                revision.ceremonyLanguage().name());
    }

    static Outcome determine(Map<HouseCode, Long> scores) {
        List<HouseCode> leaders = winners(scores);
        ResultType type = switch (leaders.size()) {
            case 1 -> ResultType.SINGLE_WINNER;
            case 4 -> ResultType.ALL_HOUSES_WIN;
            default -> ResultType.SHARED_WIN;
        };
        return new Outcome(type, Collections.unmodifiableMap(new EnumMap<>(scores)), leaders);
    }

    private static List<HouseCode> winners(Map<HouseCode, Long> scores) {
        long maximum = Collections.max(scores.values());
        return List.of(HouseCode.values()).stream().filter(house -> scores.get(house) == maximum).toList();
    }

    private static Revision row(ResultSet row, int index) throws SQLException {
        Map<HouseCode, Long> scores = new EnumMap<>(HouseCode.class);
        scores.put(GRYFFINDOR, row.getLong("gryffindor_score"));
        scores.put(SLYTHERIN, row.getLong("slytherin_score"));
        scores.put(RAVENCLAW, row.getLong("ravenclaw_score"));
        scores.put(HUFFLEPUFF, row.getLong("hufflepuff_score"));
        Outcome outcome = new Outcome(ResultType.valueOf(row.getString("result_type")),
                Collections.unmodifiableMap(scores), winners(scores));
        return new Revision(row.getLong("competition_id"), row.getLong("revision"),
                row.getObject("published_at", OffsetDateTime.class).toInstant(), outcome,
                CeremonyLanguage.valueOf(row.getString("ceremony_language")));
    }
}
