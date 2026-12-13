package org.example.repository;

import org.example.entity.PriceSnapshot;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/** Price tracker history: one row per check. */
@Repository
public interface PriceSnapshotRepository extends MongoRepository<PriceSnapshot, String> {

    List<PriceSnapshot> findByTrackerIdOrderByFetchedAtDesc(String trackerId, Pageable page);

    List<PriceSnapshot> findByTrackerIdAndFetchedAtBeforeOrderByFetchedAtDesc(String trackerId, Instant before, Pageable page);

    long countByTrackerId(String trackerId);

    void deleteByTrackerId(String trackerId);
}
