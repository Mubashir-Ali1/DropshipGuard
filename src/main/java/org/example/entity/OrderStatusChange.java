package org.example.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.OrderStatus;

import java.time.LocalDateTime;

/** One entry in an order's status history. */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class OrderStatusChange {
    private OrderStatus status;
    private LocalDateTime changedAt;
    private String note;
}
