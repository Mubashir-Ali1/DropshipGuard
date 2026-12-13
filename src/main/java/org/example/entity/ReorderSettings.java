package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

/**
 * How reorder suggestions are worked out for one client: the defaults, plus per-item overrides.
 * A client without a stored document uses {@link #defaults(String)}.
 */
@Data
@NoArgsConstructor
@Document(collection = "reorder_settings")
public class ReorderSettings {

    public static final int DEFAULT_SALES_WINDOW_DAYS = 30;
    public static final int DEFAULT_LEAD_TIME_DAYS = 14;
    public static final int DEFAULT_SAFETY_DAYS = 7;
    public static final int DEFAULT_COVER_DAYS = 30;

    @Id
    private String id;
    /** Unique (index "reorder_client_unique", created at startup). */
    private String clientId;
    /** Sales of the last N days decide how fast an item sells. */
    private int salesWindowDays = DEFAULT_SALES_WINDOW_DAYS;
    /** Supplier delivery time used when there is no purchase history. */
    private int leadTimeDays = DEFAULT_LEAD_TIME_DAYS;
    /** Extra days of stock kept as a buffer against late deliveries or a sales spike. */
    private int safetyDays = DEFAULT_SAFETY_DAYS;
    /** How many days of sales one purchase should cover. */
    private int coverDays = DEFAULT_COVER_DAYS;
    /** itemId -> overrides for that item. */
    private Map<String, ItemReorderSetting> items = new HashMap<>();
    private LocalDateTime updatedDate;
    @Version
    private Long version;

    public static ReorderSettings defaults(String clientId) {
        ReorderSettings s = new ReorderSettings();
        s.setClientId(clientId);
        return s;
    }

    public ItemReorderSetting itemSetting(String itemId) {
        return items == null ? null : items.get(itemId);
    }

    /** Overrides for one item. Null fields use the client's defaults. */
    @Data
    @NoArgsConstructor
    public static class ItemReorderSetting {
        private Integer leadTimeDays;
        private Integer safetyDays;
        private Integer coverDays;
        /** Leave the item out of suggestions and reorder alerts (discontinued, seasonal...). */
        private boolean excluded;
        private String excludedReason;

        public boolean isEmpty() {
            return leadTimeDays == null && safetyDays == null && coverDays == null && !excluded;
        }
    }
}
