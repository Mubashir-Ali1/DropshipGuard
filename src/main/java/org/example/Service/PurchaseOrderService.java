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
}
