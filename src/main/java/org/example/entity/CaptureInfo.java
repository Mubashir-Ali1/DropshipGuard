package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** How an order line came from the order capture extension (null on orders typed in the app). */
@Data
@NoArgsConstructor
public class CaptureInfo {
    public static final String SOURCE_EXTENSION = "EXTENSION";

    private String source = SOURCE_EXTENSION;
    /** UK or US. */
    private String site;
    private String storeUsername;
    private Instant firstSavedAt;
    private String firstSavedBy;
    /** Last time the page was read and the order saved or updated from it. */
    private Instant lastCheckedAt;
    private CaptureFacts lastSeen;
    /** Fields taken from the page (✔); the others are defaults or estimates (~). */
    private Set<String> fromPage = new LinkedHashSet<>();
    /** Fields the user changed in the panel: an update from the page never overwrites them. */
    private Set<String> editedFields = new LinkedHashSet<>();
    /** The page's figures didn't add up when it was saved: someone should check it. */
    private boolean needsReview;
    /** Fee line names never seen before, counted as marketplace fees. */
    private List<String> unknownFees = new ArrayList<>();
}
