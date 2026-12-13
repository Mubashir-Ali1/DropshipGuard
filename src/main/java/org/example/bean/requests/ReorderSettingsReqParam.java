package org.example.bean.requests;

import lombok.Data;
import lombok.NoArgsConstructor;

/** Change a client's reorder defaults. Null fields keep their current value. */
@Data
@NoArgsConstructor
public class ReorderSettingsReqParam {
    private Integer salesWindowDays;
    private Integer leadTimeDays;
    private Integer safetyDays;
    private Integer coverDays;
}
