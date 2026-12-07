package com.akarlova.hogwartshousecup.repository;

import com.akarlova.hogwartshousecup.entity.PointTransaction;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PointTransactionRepository extends JpaRepository<PointTransaction, Long> {

    boolean existsByActivityId(long activityId);

    boolean existsByCompetitionId(long competitionId);

    Optional<PointTransaction> findByIdAndCompetitionId(long id, long competitionId);

    @EntityGraph(attributePaths = {"house", "user", "activity", "updatedBy"})
    Page<PointTransaction> findAllByCompetitionId(long competitionId, Pageable pageable);

    @EntityGraph(attributePaths = {"house", "user", "activity", "updatedBy"})
    Page<PointTransaction> findAllByCompetitionIdAndHouseId(long competitionId, long houseId, Pageable pageable);
}
