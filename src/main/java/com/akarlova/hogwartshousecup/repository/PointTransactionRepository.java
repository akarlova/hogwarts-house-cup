package com.akarlova.hogwartshousecup.repository;

import com.akarlova.hogwartshousecup.entity.PointTransaction;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PointTransactionRepository extends JpaRepository<PointTransaction, Long> {

    boolean existsByActivityId(long activityId);

    boolean existsByCompetitionId(long competitionId);
}
