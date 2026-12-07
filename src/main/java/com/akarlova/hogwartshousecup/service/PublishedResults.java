package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.HouseCode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

@Service
public class PublishedResults {

    public enum ResultType {
        SINGLE_WINNER,
        SHARED_WIN,
        ALL_HOUSES_WIN
    }

    public record Outcome(ResultType type, Map<HouseCode, Long> scores, List<HouseCode> winners) {
    }

    public record Revision(long competitionId, long revision, Instant publishedAt, Outcome outcome) {
    }

    private final JdbcTemplate jdbc;

    PublishedResults(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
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
                     gryffindor_score, slytherin_score, ravenclaw_score, hufflepuff_score)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, revision.competitionId(), revision.revision(), revision.publishedAt().atOffset(ZoneOffset.UTC),
                actorId, revision.outcome().type().name(), scores.get(GRYFFINDOR), scores.get(SLYTHERIN),
                scores.get(RAVENCLAW), scores.get(HUFFLEPUFF));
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
                row.getObject("published_at", OffsetDateTime.class).toInstant(), outcome);
    }
}
