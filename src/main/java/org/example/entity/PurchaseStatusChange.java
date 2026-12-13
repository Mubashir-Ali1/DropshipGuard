package org.example.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.PurchaseOrderStatus;

import java.time.LocalDateTime;

/** One entry in a purchase order's status history. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PurchaseStatusChange {
    private PurchaseOrderStatus status;
    private LocalDateTime changedAt;
    private String note;
}
