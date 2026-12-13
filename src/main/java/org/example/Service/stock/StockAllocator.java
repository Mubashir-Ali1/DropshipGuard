package org.example.Service.stock;

import org.example.entity.StockBatch;

import java.util.ArrayList;
import java.util.List;

/** Pure FIFO planning: which batches an order's units come from. No database access, so it is easy to test. */
public final class StockAllocator {

    private StockAllocator() {
    }

    public record Take(StockBatch batch, int qty) {
    }

    public record Plan(List<Take> takes, int shortage) {
        public int allocated() {
            return takes.stream().mapToInt(Take::qty).sum();
        }
    }

    /**
     * @param fifoBatches batches with stock, oldest first
     * @param qty         units needed
     * @return the units to take from each batch, and how many units could not be covered
     */
    public static Plan plan(List<StockBatch> fifoBatches, int qty) {
        List<Take> takes = new ArrayList<>();
        int remaining = qty;
        for (StockBatch batch : fifoBatches) {
            if (remaining <= 0) {
                break;
            }
            int available = batch.getQtyRemaining() == null ? 0 : batch.getQtyRemaining();
            if (available <= 0) {
                continue;
            }
            int take = Math.min(remaining, available);
            takes.add(new Take(batch, take));
            remaining -= take;
        }
        return new Plan(takes, Math.max(remaining, 0));
    }
}
