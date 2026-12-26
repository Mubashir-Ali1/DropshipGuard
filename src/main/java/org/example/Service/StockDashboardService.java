package org.example.Service;

import org.example.common.CommonView;

import java.time.LocalDate;

public interface StockDashboardService {

    /**
     * Dashboard for one client and period (both dates inclusive). Missing dates mean the last 15 days;
     * an end date in the future is treated as today.
     */
    CommonView getDashboard(String zone, String clientId, LocalDate from, LocalDate to);

    /** All clients of a user side by side, with a 0-100 health score each. Same period rules as the dashboard. */
    default CommonView getOverview(String zone, String userId, LocalDate from, LocalDate to) {
        return getOverview(zone, userId, from, to, null);
    }

    /** Only the clients in {@code onlyClientIds} (null = all of the user's clients): a team member sees those they were given. */
    CommonView getOverview(String zone, String userId, LocalDate from, LocalDate to, java.util.Set<String> onlyClientIds);
}
