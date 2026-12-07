package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.repository.CompetitionRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;

@Service
public class CompetitionScores {

    public record HouseScore(HouseCode house, long points) {
    }

    private final JdbcTemplate jdbc;
    private final CompetitionAccess access;
    private final CompetitionRepository competitions;

    CompetitionScores(JdbcTemplate jdbc, CompetitionAccess access, CompetitionRepository competitions) {
        this.jdbc = jdbc;
        this.access = access;
        this.competitions = competitions;
    }

    @Transactional(readOnly = true)
    public List<HouseScore> read(long actorId, long competitionId) {
        access.approved(actorId);
        if (!competitions.existsById(competitionId)) {
            throw new ServiceException(NOT_FOUND, "Competition not found");
        }
        return totals(competitionId).entrySet().stream()
                .map(entry -> new HouseScore(entry.getKey(), entry.getValue())).toList();
    }

    Map<HouseCode, Long> totals(long competitionId) {
        Map<HouseCode, Long> totals = new EnumMap<>(HouseCode.class);
        for (HouseCode code : HouseCode.values()) {
            totals.put(code, 0L);
        }
        jdbc.query("""
                SELECT h.code, SUM(p.delta_points) AS total
                FROM point_transactions p JOIN houses h ON h.id = p.house_id
                WHERE p.competition_id = ? GROUP BY h.code
                """, row -> {
            try {
                totals.put(HouseCode.valueOf(row.getString("code")), row.getBigDecimal("total").longValueExact());
            } catch (ArithmeticException exception) {
                throw new ServiceException(CONFLICT, "House total exceeds the supported score range");
            }
        }, competitionId);
        return totals;
    }
}
