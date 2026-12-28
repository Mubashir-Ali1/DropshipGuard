package org.example.config.access;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every field of an entity or response view whose name sounds like a cost, profit, share or contact detail must say
 * who may see it ({@link OnlyWith}), or be listed below as fine for every team member. A new money field that
 * forgets it fails here instead of quietly showing a member what their role hides.
 */
class HiddenFieldsCoverageTest {

    private static final Pattern SENSITIVE = Pattern.compile(
            "(?i).*(cost|profit|margin|roi|share|value|invest|recover|payback|spend|price|email|phone|formula|leak|amount"
                    + "|cogs|shortfall|onShelf|moneyIn|onTheWay|earning|paid|refund|fee|claim|revenue|sales|total).*");

    /** Class.field shown to every member, and why. */
    private static final Set<String> FINE = Set.of(
            // What the buyer paid, eBay's fees and the shipping label: typed on every order by whoever adds it.
            "DropshipOrder.itemPrice", "DropshipOrder.shippingCharged", "DropshipOrder.shippingCost", "DropshipOrder.ebayFees",
            "DropshipOrder.otherCharges", "DropshipOrder.refund", "DropshipOrder.statusBeforeRefund",
            "SalesOrder.salePrice", "SalesOrder.ebayFees", "SalesOrder.shippingCost", "SalesOrder.otherCharges",
            "SalesOrder.refund", "SalesOrder.profitEstimated",
            // Ad fees, like the other fees, are on the order page for whoever saves it.
            "DropshipOrder.adFees", "SalesOrder.adFees",
            // What the extension last read on the order page (fees, label, refund): what every member saving it sees there.
            "CaptureFacts.*", "CaptureInfo.unknownFees",
            "DropshipRefund.amount", "DropshipRefund.returnShippingCost", "DropshipRefund.ebayFeeCredit",
            "OrderRefund.amount", "OrderRefund.returnShippingCost", "OrderRefund.ebayFeeCredit",
            "AddOrderDraft.draft",
            // Supplier contacts are the business's own (not the client's).
            "DropshipOrder.supplierEmail", "DropshipOrder.supplierPhone", "DropshipOrder.supplierClaim",
            "Item.supplierEmail", "Item.supplierPhone", "Item.sellingPrice",
            "PurchaseOrder.supplierEmail", "PurchaseOrder.supplierPhone",
            "ReorderItemView.supplierEmail", "ReorderItemView.supplierPhone",
            // Public AliExpress prices (price tracker, product look-up).
            "AliExpressProduct.*", "Sku.*", "SkuProperty.*", "PriceReading.*", "PriceChanges.*", "PriceSnapshot.*",
            "TrackedProduct.*", "DropshipReading.*", "SupplierProductView.*",
            // Settings and plain switches.
            "DropshipProfitRules.*", "DropshipProfitFormula.*", "UserPreferences.*", "ReorderSettings.*", "ClientSheetLayout.*",
            "ClientSheetSettings.*", "ReorderSettingsView.*", "StockAlert.emailSent", "StoreInfo.*",
            "Client.scheduleEmailTime", "Client.clientCurrency",
            // Counts, and ratios without money.
            "ItemStockView.totalPurchased", "PurchaseOrderView.totalOrdered", "PurchaseOrderView.totalReceived",
            "PurchaseOrderView.totalDamagedSellable", "PurchaseOrderView.totalDamaged", "PurchaseOrderView.totalShort",
            "PurchaseOrderView.totalExtra", "StockSummaryView.totalQtyRemaining", "ReorderReportView.itemsWithoutPrice",
            "ReorderSettingsView.salesWindowDays", "ReorderReportView.noSalesInWindow", "ReorderReportView.roiTarget",
            "OrdersDashboardView.roiTarget", "StockDashboardView.roiTarget", "ClientsOverviewView$ClientHealth.roiTarget",
            "StockDashboardView.noSalesInPeriod", "OrdersDashboardView$Heatmap.total", "OrdersDashboardView$ShippingSpeed.shippedTotal",
            "OrdersDashboardView$Returns.refundedAmount", "OrdersDashboardView$Returns.returnLabels", "OrdersDashboardView$Returns.feeCredits",
            "OrdersDashboardView$Returns.partialRefunds", "OrdersDashboardView$Returns.keptItemRefunds",
            "OrdersDashboardView$Kpis.sales", "OrdersDashboardView$Kpis.refunds", "OrdersDashboardView$Kpis.ebayFees",
            "OrdersDashboardView$Kpis.orderEarning", "OrdersDashboardView$Kpis.feeRate", "OrdersDashboardView$Kpis.refundedOrders",
            "OrdersDashboardView$Kpis.profitEstimated", "OrdersDashboardView$Kpis.avgOrderValue",
            "OrdersDashboardView$SeriesPoint.sales", "OrdersDashboardView$SeriesPoint.orderEarning", "OrdersDashboardView$SeriesPoint.refunds",
            "OrdersDashboardView$Waterfall.sales", "OrdersDashboardView$Waterfall.ebayFees", "OrdersDashboardView$Waterfall.adFees",
            "OrdersDashboardView$Kpis.adFees", "OrdersDashboardView$Waterfall.refunds",
            "OrdersDashboardView$ItemRow.sales", "OrdersDashboardView$ItemRow.orderEarning", "OrdersDashboardView$ItemRow.refunds",
            "OrdersDashboardView$MonthView.earningSoFar", "OrdersDashboardView$Buyers.repeatOrderShare",
            "OrdersDashboardView$GoalView.expectedByNow", "OrdersDashboardView$GoalView.projectedPct",
            "OrdersDashboardView$GoalView.neededPerDay",
            "OrdersOverviewView$ClientRow.sales", "OrdersOverviewView$ClientRow.orderEarning", "OrdersOverviewView$ClientRow.refunds",
            "OrdersOverviewView$ClientRow.goalPct", "OrdersOverviewView$CurrencyTotal.orderEarning",
            "ClientsOverviewView.totals", "OrdersOverviewView.totals",
            "ClientsOverviewView$ClientHealth.sales", "ClientsOverviewView$ClientHealth.salesChangePct",
            "ClientsOverviewView$ClientHealth.stockSales", "ClientsOverviewView$ClientHealth.dropshipSales",
            "ClientsOverviewView$CurrencyTotal.sales",
            "ClientDetailView.avgOrderValue", "ClientDetailView$Part.sales", "ClientDetailView$Part.previousSales",
            "ClientDetailView$Part.salesChangePct", "ClientDetailView$Part.salesSharePct", "ClientDetailView$Part.refunded",
            "ClientDetailView$Part.profitEstimated", "ClientDetailView$Point.stockSales", "ClientDetailView$Point.dropshipSales",
            "ClientDetailView$Product.sales", "ClientDetailView$DropshipSide.productsWithoutCost",
            "ClientDetailView$DropshipSide.customFormula", "ClientDetailView$ClientRoi.paidBackInPeriod",
            "ClientDetailView$ClientRoi.wontPayBack", "ClientDetailView$ClientRoi.avgDaysToPayBack",
            "StockDashboardView$Kpis.revenue", "StockDashboardView$Kpis.profitEstimated", "StockDashboardView$SeriesPoint.revenue",
            "StockDashboardView$ItemPerformance.revenue", "StockDashboardView$MatrixPoint.revenue",
            "StockDashboardView$PaybackSummary.*", "StockDashboardView$PaybackRow.*", "StockDashboardView$MoneyLeaks.*",
            "StockDashboardView$Leak.*", "StockDashboardView$CostTrend.*", "StockDashboardView$CostPoint.*",
            "StockDashboardView$AbcSummary.aItemTitles", "StockDashboardView$SupplierRow.flags",
            "PaybackView.estimated", "PaybackView.paidBackOn", "PaybackView.daysToPayBack", "PaybackView.projectedDaysToPayBack",
            "ReorderItemView.roiEstimated", "SalesOrder.returnReason", "Client.roiTarget",
            "DropshipRefund.refundDate", "OrderRefund.refundDate", "ReorderReportView.noSales", "ClientDetailView$ClientRoi.noSales",
            "ClientDetailView$StockSide.unitsOnTheWay", "StockDashboardView.unitsOnTheWay",
            // Inside a list that is hidden as a whole (estimatedSpend).
            "ReorderReportView$Money.amount",
            // Sign-in accounts: never sent as they are (UserView), and a member's own e-mail is theirs.
            "Users.email",
            "ItemStockView.damagedQty", "PurchaseOrderView$Line.line");

    @Test
    void everyMoneyOrContactFieldSaysWhoMaySeeIt() throws Exception {
        Set<String> missing = new TreeSet<>();
        int checked = 0;
        for (Class<?> c : classes("org.example.entity", "org.example.bean.response")) {
            for (Field f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic() || !SENSITIVE.matcher(f.getName()).matches()) {
                    continue;
                }
                checked++;
                String simple = c.getName().substring(c.getPackageName().length() + 1);
                String key = simple + "." + f.getName();
                String outer = simple.contains("$") ? simple.substring(0, simple.indexOf('$')) : simple;
                boolean fine = FINE.contains(key) || FINE.contains(simple + ".*") || FINE.contains(outer + ".*")
                        || FINE.contains(c.getSimpleName() + "." + f.getName()) || FINE.contains(c.getSimpleName() + ".*");
                if (f.getAnnotation(OnlyWith.class) == null && !fine) {
                    missing.add(key);
                }
            }
        }
        assertTrue(checked > 100, "found " + checked + " fields: is the scan still finding the classes?");
        assertEquals(Set.of(), missing, "mark these @OnlyWith(...) or list them in FINE");
    }

    @Test
    void theHiddenOnesUseRealPermissions() throws Exception {
        for (Class<?> c : classes("org.example.entity", "org.example.bean.response")) {
            for (Field f : c.getDeclaredFields()) {
                OnlyWith only = f.getAnnotation(OnlyWith.class);
                if (only != null) {
                    assertTrue(only.value().length > 0, c.getName() + "." + f.getName());
                    for (Perm p : only.value()) {
                        assertTrue(p != Perm.ANYONE, c.getName() + "." + f.getName() + " can't be limited to ANYONE");
                    }
                }
            }
        }
    }

    /** The classes (inner ones included) compiled into these packages. */
    static List<Class<?>> classes(String... packages) throws Exception {
        List<Class<?>> out = new ArrayList<>();
        for (String pkg : packages) {
            // Main and test classes both have these folders: look in every one, leave the tests out.
            var urls = HiddenFieldsCoverageTest.class.getClassLoader().getResources(pkg.replace('.', '/'));
            assertTrue(urls.hasMoreElements(), pkg);
            while (urls.hasMoreElements()) {
                URL url = urls.nextElement();
                File[] files = new File(url.toURI()).listFiles((d, n) -> n.endsWith(".class") && !n.contains("Test"));
                assertNotNull(files, pkg);
                for (File f : files) {
                    out.add(Class.forName(pkg + "." + f.getName().substring(0, f.getName().length() - ".class".length())));
                }
            }
        }
        return out;
    }
}
