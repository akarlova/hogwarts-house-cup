package com.akarlova.hogwartshousecup.repository;

import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByUsername(String username);

    boolean existsByUsername(String username);

    @Query("select u from User u where lower(trim(u.username)) = :username")
    List<User> findByNormalizedUsername(@Param("username") String username);

    @EntityGraph(attributePaths = "house")
    List<User> findAllByRoleAndStatusOrderByUsername(UserRole role, UserStatus status);

    long countByRole(UserRole role);

    @Override
    @EntityGraph(attributePaths = "house")
    Page<User> findAll(Pageable pageable);
}
