package org.example.bean.requests;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Overrides for one item. The whole override is replaced: a null number means "use the client's default".
 * Send reset=true to drop every override for the item.
 */
@Data
@NoArgsConstructor
public class ReorderItemSettingsReqParam {
    private Integer leadTimeDays;
    private Integer safetyDays;
    private Integer coverDays;
    private boolean excluded;
    private String excludedReason;
    private boolean reset;
}
