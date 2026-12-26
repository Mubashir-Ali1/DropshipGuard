package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;
import org.springframework.data.mongodb.core.mapping.Field;
import org.springframework.data.mongodb.core.mapping.FieldType;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import org.example.config.access.OnlyWith;
import org.example.config.access.Perm;

/** A client's monthly sales goal for stock orders (one per client), shown on the orders dashboard. */
@Data
@NoArgsConstructor
@Document(collection = "order_goal")
public class OrderGoal {
    @Id
    private String id;
    @Indexed(unique = true)
    private String clientId;
    /** Net profit to reach each calendar month. Null when only an orders goal is set. */
    @Field(targetType = FieldType.DECIMAL128)
    @OnlyWith(Perm.SEE_PROFIT)
    private BigDecimal monthlyProfitTarget;
    /** Orders to reach each calendar month. Optional. */
    private Integer monthlyOrdersTarget;
    private LocalDateTime createdDate;
    private LocalDateTime updatedDate;
    @Version
    private Long version;
}
