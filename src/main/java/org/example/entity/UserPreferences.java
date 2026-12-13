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
 * A user's display choices (theme, the period picked on each dashboard, the selected client, export columns…),
 * so they follow the user to any computer. One document per user. Kept as a list of key / value pairs because the
 * keys contain dots, which MongoDB field names can't.
 */
@Data
@NoArgsConstructor
@Document(collection = "user_preferences")
public class UserPreferences {

    /** The user's id. */
    @Id
    private String userId;
    private List<Item> items = new ArrayList<>();
    private Instant updatedAt;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Item {
        private String key;
        /** As the page saves it (plain text or JSON text). */
        private String value;
    }
}
