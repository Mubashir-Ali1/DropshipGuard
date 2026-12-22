package org.example.entity;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * A named set of permissions in one VA's team (e.g. "Order entry"), given to team members on the My team page.
 * Each VA starts with a few ready-made roles ({@link #preset}) and can change, copy or delete them.
 */
@Data
@NoArgsConstructor
@Document(collection = "team_roles")
public class TeamRole {
    @Id
    private String id;
    /** The VA (or owner) whose team this role belongs to. */
    @Indexed
    private String vaId;
    private String name;
    private String description;
    /** {@link org.example.config.access.Perm} names. */
    private List<String> permissions = new ArrayList<>();
    /** Which ready-made role this started as (ORDER_ENTRY…), or null for one the VA made. */
    private String preset;
    /** Orders dated more than this many days ago are locked for the role's members (null = no lock). */
    private Integer lockAfterDays;
    /** Members change and delete only orders they added themselves. */
    private Boolean ownOrdersOnly;
    private Instant createdAt;
    private Instant updatedAt;
    private String createdBy;
    private String updatedBy;
}
