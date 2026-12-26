package org.example.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * One thing someone did in a VA's workspace, for the activity log on My team, e.g. "Sara changed order 12-345:
 * Sale price £26.00 → £20.00". Only the VA (and the owner in their own workspace) reads it. Kept a year.
 */
@Data
@NoArgsConstructor
@Document(collection = "team_activity")
public class ActivityEntry {
    @Id
    private String id;
    /** Whose workspace: the VA's id (a member's VA). */
    private String vaId;
    private Instant at;
    private String userId;
    /** The name at the time (people get renamed or removed). */
    private String userName;
    /** MEMBER / VA / OWNER at the time. */
    private String userRole;
    private String clientId;
    private String clientName;
    /** DROPSHIP, STOCK, PURCHASES, ITEMS, CLIENTS, TEAM. */
    private String area;
    /** ADDED, CHANGED, DELETED, RESTORED, STATUS, REFUND, REFUND_REMOVED, ... (for icons and filters). */
    private String action;
    /** What happened, after the person's name: "added order 12-345 (Desk Lamp)". */
    private String summary;
    /** Field by field, for changes: "Sale price: £26.00 → £20.00". */
    private List<Change> changes = new ArrayList<>();
    /** The id of what it was about (order, purchase, member…). */
    private String ref;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Change {
        private String label;
        private String from;
        private String to;
    }
}
