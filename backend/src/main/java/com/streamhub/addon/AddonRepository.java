package com.streamhub.addon;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AddonRepository extends JpaRepository<Addon, Long> {
    List<Addon> findAllByOrderByPositionAscIdAsc();

    Optional<Addon> findByUrlHash(String urlHash);
}
