package org.example.bean.response;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/** Stock overview for one client. */
@Data
@NoArgsConstructor
public class StockSummaryView {
    private String clientId;
    private String currency;
    private int itemCount;
    private int totalQtyRemaining;
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal totalStockValue;
    private int lowStockItems;
    private int outOfStockItems;
    private int oversoldItems;
    /** Units sold that are still waiting for stock, across all items. */
    private int backorderedUnits;
    private int unreadAlerts;
    /** Units on purchase orders not received yet. */
    private int incomingUnits;
    private int openPurchaseOrders;
    /** Open purchase orders whose expected date has passed. */
    private int latePurchaseOrders;
    private List<ItemStockView> items;
}
