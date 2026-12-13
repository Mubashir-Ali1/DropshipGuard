package org.example.bean.requests;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.PurchaseOrderStatus;

@Data
@NoArgsConstructor
public class PurchaseOrderStatusReqParam {
    /** ORDERED, IN_TRANSIT or CANCELLED. Use the receive endpoint for RECEIVED. */
    private PurchaseOrderStatus status;
    private String note;
}
