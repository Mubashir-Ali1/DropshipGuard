package org.example.repository;

import org.example.entity.StockSnapshot;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface StockSnapshotRepository extends MongoRepository<StockSnapshot, String> {
    List<StockSnapshot> findByClientIdAndDateBetweenOrderByDateAsc(String clientId, LocalDate from, LocalDate to);

    Optional<StockSnapshot> findByClientIdAndDate(String clientId, LocalDate date);
}
