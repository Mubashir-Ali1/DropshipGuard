package org.example.Service;

import org.example.bean.requests.AddOrderReqParam;
import org.example.bean.requests.UpdateOrderStatusReqParam;
import org.example.common.CommonView;
import org.example.enums.OrderStatus;

import java.time.LocalDate;

public interface SalesOrderService {
    CommonView createOrder(String zone, AddOrderReqParam req);
    CommonView getOrderById(String zone, String orderId);
    CommonView getOrdersByClientId(String zone, String clientId, OrderStatus status, LocalDate from, LocalDate to);
    CommonView updateOrder(String zone, String orderId, AddOrderReqParam req);
    CommonView updateOrderStatus(String zone, String orderId, UpdateOrderStatusReqParam req);
    CommonView deleteOrder(String zone, String orderId);
    CommonView refundOrder(String zone, String orderId, org.example.bean.requests.RefundOrderReqParam req);
    CommonView removeRefund(String zone, String orderId);
    CommonView getOrderStatuses();
}
