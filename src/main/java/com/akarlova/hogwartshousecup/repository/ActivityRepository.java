package com.akarlova.hogwartshousecup.repository;

import com.akarlova.hogwartshousecup.entity.Activity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ActivityRepository extends JpaRepository<Activity, Long> {
}
