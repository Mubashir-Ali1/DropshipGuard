package org.example.repository;

import org.example.entity.StockBatch;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface StockBatchRepository extends MongoRepository<StockBatch, String> {

    /** Batches with stock left, oldest first: the FIFO order used for deductions. */
    List<StockBatch> findByItemIdAndQtyRemainingGreaterThanOrderByPurchaseDateAscBatchNumberAsc(String itemId, Integer qty);

    List<StockBatch> findByItemIdOrderByPurchaseDateAscBatchNumberAsc(String itemId);

    List<StockBatch> findByItemIdIn(Collection<String> itemIds);

    List<StockBatch> findByClientId(String clientId);

    Optional<StockBatch> findTopByItemIdOrderByBatchNumberDesc(String itemId);

    boolean existsByItemId(String itemId);

    void deleteByItemId(String itemId);
}
