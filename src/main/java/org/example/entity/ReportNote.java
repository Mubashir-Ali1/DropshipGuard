package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** The note printed on a client's report (one per client and report: the client report and the orders report). */
@Data
@NoArgsConstructor
@Document(collection = "report_notes")
public class ReportNote {

    @Id
    private String id;
    private String clientId;
    /** client = Client report, orders = Orders report. */
    private String kind;
    private String note;
    private Instant updatedAt;
    private String updatedBy;
}
