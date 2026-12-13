package org.example.Service;

import org.example.bean.requests.ReorderItemSettingsReqParam;
import org.example.bean.requests.ReorderSettingsReqParam;
import org.example.common.CommonView;

public interface ReorderService {

    /** Reorder suggestions for every item of the client. */
    CommonView getSuggestions(String zone, String clientId);

    /** Just the counts (order now / soon), for badges. */
    CommonView getCount(String zone, String clientId);

    CommonView getSettings(String zone, String clientId);

    CommonView updateSettings(String zone, String clientId, ReorderSettingsReqParam req);

    CommonView updateItemSettings(String zone, String clientId, String itemId, ReorderItemSettingsReqParam req);

    /** The full report for one client (used by the dashboard). */
    org.example.bean.response.ReorderReportView reportFor(org.example.entity.Client client);

    /** Raises a REORDER alert for the item if it now needs ordering (and wasn't alerted recently). */
    void checkItem(String itemId);

    /** Same check for every item of every client (scheduled). */
    void checkAllClients();
}
