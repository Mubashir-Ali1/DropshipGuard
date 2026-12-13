package org.example.Service.reorder;

/** Published when an item's stock goes down, so its reorder status is checked after the change is committed. */
public record ReorderCheckEvent(String itemId) {
}
