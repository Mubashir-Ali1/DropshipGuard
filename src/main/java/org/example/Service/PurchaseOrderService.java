package org.example.Service;

import org.example.bean.requests.PurchaseOrderReqParam;
import org.example.bean.requests.PurchaseOrderStatusReqParam;
import org.example.bean.requests.ReceivePurchaseOrderReqParam;
import org.example.common.CommonView;
import org.example.enums.PurchaseOrderStatus;

public interface PurchaseOrderService {
    CommonView create(String zone, PurchaseOrderReqParam req);
    CommonView getById(String zone, String id);
    CommonView getByClientId(String zone, String clientId, PurchaseOrderStatus status);
    CommonView getByItemId(String zone, String itemId);
    CommonView update(String zone, String id, PurchaseOrderReqParam req);
    CommonView updateStatus(String zone, String id, PurchaseOrderStatusReqParam req);
    CommonView receive(String zone, String id, ReceivePurchaseOrderReqParam req);
    CommonView undoReceive(String zone, String id);
    CommonView delete(String zone, String id);
    /** Deletes several purchases of one client (the ticked rows): all go to the Trash, or none when one can't go. */
    CommonView deleteMany(String zone, String clientId, java.util.List<String> ids);
    /** Puts a purchase from the Trash back (a received one adds its stock again). */
    org.example.entity.PurchaseOrder restoreFromTrash(org.example.entity.PurchaseOrder po);
}
