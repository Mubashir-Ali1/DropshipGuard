package org.example.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.example.Service.PurchaseOrderService;
import org.example.Service.SalesOrderService;
import org.example.Service.auth.AuthService.AuthUser;
import org.example.Service.dropship.DropshipDataService;
import org.example.Service.team.TrashService;
import org.example.Service.team.TrashService.TrashView;
import org.example.Util.URIs;
import org.example.common.BusinessException;
import org.example.common.CommonView;
import org.example.config.AuthInterceptor;
import org.example.config.access.Access;
import org.example.config.access.Access.Rule;
import org.example.entity.DropshipOrder;
import org.example.entity.PurchaseOrder;
import org.example.entity.SalesOrder;
import org.example.entity.TrashItem;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * My team → Trash: deleted orders, products and purchases of the VA's workspace, kept 30 days. Only the VA (or the
 * owner) sees it and brings things back; team members can't call any of this.
 */
@RestController
@org.springframework.web.bind.annotation.CrossOrigin(origins = "*")
@Tag(name = "Team")
@Access(Rule.MANAGER)
@RequestMapping(value = URIs.BASE + "/team/trash", produces = MediaType.APPLICATION_JSON_VALUE)
public class TrashController {

    private final TrashService trash;
    private final DropshipDataService dropship;
    private final SalesOrderService stockOrders;
    private final PurchaseOrderService purchases;

    public TrashController(TrashService trash, DropshipDataService dropship, SalesOrderService stockOrders, PurchaseOrderService purchases) {
        this.trash = trash;
        this.dropship = dropship;
        this.stockOrders = stockOrders;
        this.purchases = purchases;
    }

    @Operation(summary = "What is in the Trash, newest first", description = "Each entry is deleted for good 30 days after it was deleted.")
    @GetMapping
    public CommonView list(HttpServletRequest http) {
        List<TrashView> list = trash.list(AuthInterceptor.current(http));
        return new CommonView(200, list.isEmpty() ? "The Trash is empty" : list.size() + " item(s) in the Trash", list);
    }

    @Operation(summary = "Put something back where it was",
            description = "Refused (409) when its client or item was deleted since, or its order number was added again.")
    @PostMapping("/{id}/restore")
    public CommonView restore(@PathVariable String id, HttpServletRequest http) {
        AuthUser va = AuthInterceptor.current(http);
        TrashItem t = trash.require(va, id);
        String message;
        Object back;
        switch (t.getKind()) {
            case TrashItem.DROP_ORDER -> {
                DropshipOrder o = dropship.restoreOrder(trash.read(t, DropshipOrder.class));
                back = o;
                message = "Order " + o.getOrderNumber() + " is back in " + t.getClientName() + "'s dropshipping orders";
            }
            case TrashItem.DROP_PRODUCT -> {
                TrashItem.ProductBundle b = trash.read(t, TrashItem.ProductBundle.class);
                int n = dropship.restoreProduct(b);
                int skipped = b.getOrders().size() - n;
                back = Map.of("productId", b.getProduct().getId(), "orders", n, "skipped", skipped);
                message = "\"" + b.getProduct().getTitle() + "\" is back with " + n + " order" + (n == 1 ? "" : "s")
                        + (skipped > 0 ? ". " + skipped + " order(s) were added again meanwhile, so they stayed out" : "");
            }
            case TrashItem.STOCK_ORDER -> {
                SalesOrder o = stockOrders.restoreFromTrash(trash.read(t, SalesOrder.class));
                back = o;
                message = "Order " + o.getEbayOrderNumber() + " is back in " + t.getClientName() + "'s stock orders"
                        + (o.isActive() ? (o.getShortageQty() != null && o.getShortageQty() > 0
                        ? ". " + o.getShortageQty() + " unit(s) are waiting for stock" : ". Its units were taken from stock again") : "");
            }
            case TrashItem.PURCHASE -> {
                PurchaseOrder before = trash.read(t, PurchaseOrder.class);
                String oldCode = before.getCode();
                PurchaseOrder po = purchases.restoreFromTrash(before);
                back = Map.of("id", po.getId(), "code", po.getCode());
                message = "Purchase " + po.getCode() + " is back"
                        + (oldCode != null && !oldCode.equals(po.getCode()) ? " (" + oldCode + " was taken meanwhile, so it got a new number)" : "");
            }
            default -> throw BusinessException.badRequest("This kind of item can't be restored.");
        }
        trash.remove(t);
        return new CommonView(200, message, back);
    }

    @Operation(summary = "Delete one entry for good")
    @DeleteMapping("/{id}")
    public CommonView delete(@PathVariable String id, HttpServletRequest http) {
        trash.remove(trash.require(AuthInterceptor.current(http), id));
        return new CommonView(200, "Deleted for good", null);
    }

    @Operation(summary = "Empty the Trash (everything is deleted for good)")
    @DeleteMapping
    public CommonView empty(HttpServletRequest http) {
        long n = trash.empty(AuthInterceptor.current(http));
        return new CommonView(200, n == 0 ? "The Trash was already empty" : n + " item(s) deleted for good", null);
    }
}
