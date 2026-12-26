package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/**
 * A client's stock at the end of one day (units and value at real cost). Taken daily, so the dashboard can
 * show exact average stock value, turnover and history instead of estimating them.
 * One per client per day (unique index "client_snapshot_date").
 */
@Data
@NoArgsConstructor
@Document(collection = "stock_snapshot")
public class StockSnapshot {
    @Id
    private String id;
    private String clientId;
    private LocalDate date;
    private int units;
    /** Value of the units in stock at their real (landed) cost, in {@link #currency}. */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.STOCK_COSTS)
    private BigDecimal value;
    private String currency;
    private LocalDateTime takenAt;
}
