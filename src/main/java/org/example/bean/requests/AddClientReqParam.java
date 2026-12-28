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
    /** The client's stores. Null = keep the current ones (an older form that doesn't know them); empty = remove all. */
    private java.util.List<org.example.entity.ClientStore> stores;
    /** Null = keep the current one (older forms don't send these). */
    private org.example.enums.SellerType sellerType;
    private org.example.enums.VatMode vatMode;
    private java.math.BigDecimal vatRate;
    private java.time.LocalDate vatFrom;
    private java.math.BigDecimal monthlyAdsCost;
}
