package org.example.bean.requests;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.OrderStatus;
import org.example.enums.ReturnReason;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class UpdateOrderStatusReqParam {
    private OrderStatus status;
    private String note;
    /** RETURN_REQUESTED only: why the buyer is sending it back. */
    private ReturnReason returnReason;
    /** RETURN_REQUESTED only: tracking number of the return parcel. */
    private String returnTrackingNumber;

    public UpdateOrderStatusReqParam(OrderStatus status, String note) {
        this.status = status;
        this.note = note;
    }
}
