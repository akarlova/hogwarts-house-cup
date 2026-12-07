package com.akarlova.hogwartshousecup.repository;

import com.akarlova.hogwartshousecup.entity.Activity;
import com.akarlova.hogwartshousecup.entity.ActivityStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ActivityRepository extends JpaRepository<Activity, Long> {

    Optional<Activity> findByIdAndCompetitionId(long id, long competitionId);

    List<Activity> findAllByCompetitionIdOrderById(long competitionId);

    boolean existsByCompetitionIdAndTieBreakerTrueAndStatusNot(long competitionId, ActivityStatus status);

    long countByCompetitionIdAndTieBreakerFalseAndStatusNot(long competitionId, ActivityStatus status);

    boolean existsByCompetitionIdAndStatus(long competitionId, ActivityStatus status);
}
