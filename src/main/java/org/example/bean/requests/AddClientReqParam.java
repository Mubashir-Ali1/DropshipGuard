package org.example.bean.requests;


import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.ClientSchedulerEmailTime;

import java.time.LocalDateTime;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class AddClientReqParam {
    private String id;
    private String userId;
    private String clientName;
    private LocalDateTime createdDate;
    private String clientEmail;
    private String clientPhone;
    private String clientCountry;
    private String clientState;
    private String clientCity;
    private String clientCurrency;
    private int clientProfitShare;
    private ClientSchedulerEmailTime scheduleEmailTime;
    /** ROI target in percent. Null = keep the current one (default 25% on a new client). */
    private Integer roiTarget;
}
