package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;

/** An order the user told the extension to ignore (a test sale, a personal sale): never offered for saving. */
@Data
@NoArgsConstructor
@Document(collection = "capture_ignored")
public class CaptureIgnore {
    @Id
    private String id;
    private String clientId;
    /** Order number without spaces, lower case. */
    private String orderKey;
    private String orderNumber;
    private Instant ignoredAt;
    private String ignoredBy;
}
