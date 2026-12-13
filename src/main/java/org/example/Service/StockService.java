package org.example.Service;

import org.example.bean.requests.AddBatchReqParam;
import org.example.bean.response.ItemStockView;
import org.example.common.CommonView;
import org.example.entity.Client;
import org.example.entity.Item;
import org.example.entity.StockBatch;

import java.util.List;

public interface StockService {
    CommonView addBatch(String zone, AddBatchReqParam req);
    CommonView getBatchById(String zone, String batchId);
    CommonView getBatchesByItemId(String zone, String itemId);
    CommonView updateBatch(String zone, String batchId, AddBatchReqParam req);
    CommonView deleteBatch(String zone, String batchId);

    CommonView getStockSummary(String zone, String clientId);

    CommonView getAlerts(String zone, String clientId, boolean unreadOnly);
    CommonView markAlertRead(String zone, String alertId);
    CommonView markAllAlertsRead(String zone, String clientId);

    /** Creates a batch and fills waiting orders. Caller must already be inside a transaction. */
    StockBatch createBatchInTransaction(Item item, Client client, AddBatchReqParam req);

    /** Stock totals for the given items (one database round-trip for batches, one for backorders). */
    List<ItemStockView> buildViews(List<Item> items);
}
