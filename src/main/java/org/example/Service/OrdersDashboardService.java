package org.example.Service;

import org.example.bean.requests.OrderGoalReqParam;
import org.example.common.CommonView;

import java.time.LocalDate;

public interface OrdersDashboardService {
    CommonView getDashboard(String zone, String clientId, LocalDate from, LocalDate to);

    CommonView getOverview(String zone, String userId, LocalDate from, LocalDate to);

    CommonView getGoal(String zone, String clientId);

    CommonView saveGoal(String zone, String clientId, OrderGoalReqParam req);

    CommonView deleteGoal(String zone, String clientId);
}
