package org.example.repository;

import org.example.entity.StockAlert;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface StockAlertRepository extends MongoRepository<StockAlert, String> {
    List<StockAlert> findByClientIdOrderByCreatedDateDesc(String clientId);

    List<StockAlert> findByClientIdAndReadFalseOrderByCreatedDateDesc(String clientId);

    long countByClientIdAndReadFalse(String clientId);

    void deleteByItemId(String itemId);

    /** Reorder alerts are not repeated for an item within a few days. */
    boolean existsByItemIdAndTypeAndCreatedDateAfter(String itemId, org.example.enums.StockAlertType type,
                                                     java.time.LocalDateTime after);
}
