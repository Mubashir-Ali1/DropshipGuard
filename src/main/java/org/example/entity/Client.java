package org.example.entity;


import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import org.example.enums.ClientSchedulerEmailTime;

import java.time.LocalDateTime;


@Data
@NoArgsConstructor
@Document(collection = "client")
public class Client {
    @Id
    @Indexed
    private String id;
    private String clientName;
    @Indexed
    private LocalDateTime createdDate;
    @Indexed
    private String clientEmail;
    private String clientPhone;
    private String clientCountry;
    private String clientState;
    private String clientCity;
    private String userId;
    private String clientCurrency;
    /** The client's (eBay account owner's) share of the profit, percent. The VA keeps the rest (100 - this). */
    private int clientProfitShare;
    private ClientSchedulerEmailTime scheduleEmailTime;
    /** Custom profit formula for this client's orders. Null = the default formula. */
    private String profitFormula;
    /**
     * Return on investment this client aims for, percent (ROI = profit ÷ all costs, eBay fees included). Colours ROI
     * green at or above it, amber between 0 and it, red below 0. Null = {@link #DEFAULT_ROI_TARGET}.
     */
    private Integer roiTarget;

    public static final int DEFAULT_ROI_TARGET = 25;
    public static final int MAX_ROI_TARGET = 1000;
}
