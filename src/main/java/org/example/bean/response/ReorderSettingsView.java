package org.example.bean.response;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.entity.ReorderSettings;

import java.time.LocalDateTime;

/** A client's reorder defaults (without the per-item overrides). */
@Data
@NoArgsConstructor
public class ReorderSettingsView {
    private String clientId;
    private int salesWindowDays;
    private int leadTimeDays;
    private int safetyDays;
    private int coverDays;
    /** False while the client still uses the built-in defaults. */
    private boolean saved;
    private LocalDateTime updatedDate;

    public static ReorderSettingsView of(ReorderSettings s) {
        ReorderSettingsView v = new ReorderSettingsView();
        v.setClientId(s.getClientId());
        v.setSalesWindowDays(s.getSalesWindowDays());
        v.setLeadTimeDays(s.getLeadTimeDays());
        v.setSafetyDays(s.getSafetyDays());
        v.setCoverDays(s.getCoverDays());
        v.setSaved(s.getId() != null);
        v.setUpdatedDate(s.getUpdatedDate());
        return v;
    }
}
