package org.example.repository;

import org.example.entity.SalesOrder;
import org.example.enums.OrderStatus;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface SalesOrderRepository extends MongoRepository<SalesOrder, String> {

    boolean existsByClientIdAndEbayOrderNumberAndItemId(String clientId, String ebayOrderNumber, String itemId);

    /** Same order line: variationKey is "" when the listing has no variation. */
    boolean existsByClientIdAndEbayOrderNumberAndItemIdAndVariationKey(String clientId, String ebayOrderNumber, String itemId, String variationKey);

    boolean existsByItemId(String itemId);

    List<SalesOrder> findByClientId(String clientId);

    /** Orders waiting for stock, oldest first, so new batches fill them in the order they were sold. */
    List<SalesOrder> findByItemIdAndShortageQtyGreaterThanAndStatusNotInOrderByOrderDateAscCreatedDateAsc(
            String itemId, Integer qty, Collection<OrderStatus> excluded);

    List<SalesOrder> findByItemIdInAndShortageQtyGreaterThanAndStatusNotIn(
            Collection<String> itemIds, Integer qty, Collection<OrderStatus> excluded);

    List<SalesOrder> findByAllocationsBatchId(String batchId);

    List<SalesOrder> findByAllocationsBatchIdIn(java.util.Collection<String> batchIds);

    /** Refunded orders recorded before refunds were tracked (see RefundBackfill). */
    List<SalesOrder> findByStatusAndRefundIsNull(OrderStatus status);

    /** Every order of a client that has a refund (full or partial), for the dashboard's money leaks. */
    List<SalesOrder> findByClientIdAndRefundIsNotNull(String clientId);

    /** Sales of a client in a date range (to exclusive), for the dashboard. */
    @org.springframework.data.mongodb.repository.Query(
            "{ 'clientId': ?0, 'orderDate': { $gte: ?1, $lt: ?2 }, 'status': { $nin: ?3 } }")
    List<SalesOrder> findInRange(String clientId, java.time.LocalDateTime from, java.time.LocalDateTime to,
                                 Collection<OrderStatus> excluded);

    /** Cancelled / refunded orders of a client (money leaks). */
    List<SalesOrder> findByClientIdAndStatusIn(String clientId, Collection<OrderStatus> statuses);

    /** Orders still waiting for stock (any date). */
    List<SalesOrder> findByClientIdAndShortageQtyGreaterThanAndStatusNotIn(String clientId, Integer qty, Collection<OrderStatus> excluded);

    /** Sales of a client since a date, for reorder suggestions (cancelled/refunded passed as excluded). */
    List<SalesOrder> findByClientIdAndOrderDateGreaterThanEqualAndStatusNotIn(
            String clientId, java.time.LocalDateTime from, Collection<OrderStatus> excluded);
}
