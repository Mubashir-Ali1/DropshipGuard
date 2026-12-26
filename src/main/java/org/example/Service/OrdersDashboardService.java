package org.example.Service;

import org.example.bean.requests.OrderGoalReqParam;
import org.example.common.CommonView;

import java.time.LocalDate;

public interface OrdersDashboardService {
    CommonView getDashboard(String zone, String clientId, LocalDate from, LocalDate to);

    default CommonView getOverview(String zone, String userId, LocalDate from, LocalDate to) {
        return getOverview(zone, userId, from, to, null);
    }

    /** Only the clients in {@code onlyClientIds} (null = all of the user's clients): a team member sees those they were given. */
    CommonView getOverview(String zone, String userId, LocalDate from, LocalDate to, java.util.Set<String> onlyClientIds);

    CommonView getGoal(String zone, String clientId);

    CommonView saveGoal(String zone, String clientId, OrderGoalReqParam req);

    CommonView deleteGoal(String zone, String clientId);
}
