package org.example.repository;

import org.example.entity.PurchaseOrder;
import org.example.enums.PurchaseOrderStatus;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface PurchaseOrderRepository extends MongoRepository<PurchaseOrder, String> {

    List<PurchaseOrder> findByClientIdOrderByOrderDateDescPoNumberDesc(String clientId);

    List<PurchaseOrder> findByClientIdAndStatusInOrderByOrderDateDescPoNumberDesc(String clientId, Collection<PurchaseOrderStatus> statuses);

    Optional<PurchaseOrder> findTopByClientIdOrderByPoNumberDesc(String clientId);

    boolean existsByClientIdAndPoNumber(String clientId, Integer poNumber);

    List<PurchaseOrder> findByLinesItemIdOrderByOrderDateDescPoNumberDesc(String itemId);

    List<PurchaseOrder> findByLinesItemIdInAndStatusIn(Collection<String> itemIds, Collection<PurchaseOrderStatus> statuses);

    boolean existsByLinesItemIdAndStatusNot(String itemId, PurchaseOrderStatus status);
}
