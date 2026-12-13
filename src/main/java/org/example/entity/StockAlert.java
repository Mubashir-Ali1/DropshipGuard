package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.StockAlertType;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;

/** An in-app notification about an item's stock. Also emailed to the account owner when mail is configured. */
@Data
@NoArgsConstructor
@Document(collection = "stock_alert")
public class StockAlert {
    @Id
    private String id;
    @Indexed
    private String clientId;
    private String itemId;
    private String itemNumber;
    private String itemTitle;
    private StockAlertType type;
    private Integer remainingQty;
    private Integer threshold;
    private Integer shortageQty;
    private String message;
    private boolean read;
    private boolean emailSent;
    @Indexed
    private LocalDateTime createdDate;
}
