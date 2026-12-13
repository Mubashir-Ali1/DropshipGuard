package org.example.Service.aliexpress;

import lombok.RequiredArgsConstructor;
import org.example.common.BusinessException;
import org.example.entity.Item;
import org.example.enums.SourcingType;
import org.example.repository.ClientRepository;
import org.example.repository.ItemRepository;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Keeps stock and dropshipping apart. Items in the stock list (Item collection: purchases, batches, FIFO cost)
 * are STOCK; supplier lookups and checks are only for DROPSHIP products, so an eBay item that is a stock item
 * for this client is refused with a clear message instead of spending an AliExpress call on it.
 */
@Component
@RequiredArgsConstructor
public class SourcingGuard {

    private final ItemRepository itemRepository;
    private final ClientRepository clientRepository;

    public record Check(SourcingType type, String itemId, String itemTitle, String message) {
    }

    /** What the app already knows about this eBay item for this client. type is null when it isn't a known stock item. */
    public Check check(String clientId, String itemNumber) {
        if (clientId == null || clientId.isBlank()) {
            throw BusinessException.badRequest("Choose a client first");
        }
        if (!clientRepository.existsById(clientId.trim())) {
            throw BusinessException.notFound("Client not found. It may have been deleted.");
        }
        if (itemNumber == null || itemNumber.isBlank()) {
            return new Check(null, null, null, "No eBay item number given, so it can't be matched to your stock list.");
        }
        Optional<Item> stock = itemRepository.findByClientIdAndItemNumber(clientId.trim(), itemNumber.trim());
        return stock.map(i -> new Check(SourcingType.STOCK, i.getId(), i.getItemTitle(),
                        stockMessage(i.getItemTitle(), itemNumber.trim())))
                .orElseGet(() -> new Check(null, null, null, "Not in your stock list, so it can be a dropshipping product."));
    }

    /** Throws 409 when the eBay item is a stock item for this client. No-op without client or item number. */
    public void assertNotStock(String clientId, String itemNumber) {
        if (clientId == null || clientId.isBlank() || itemNumber == null || itemNumber.isBlank()) {
            return;
        }
        Check c = check(clientId, itemNumber);
        if (c.type() == SourcingType.STOCK) {
            throw BusinessException.conflict(c.message());
        }
    }

    static String stockMessage(String title, String itemNumber) {
        return "\"" + (title == null ? "This item" : title) + "\" (#" + itemNumber + ") is a stock item. Supplier checks are only for "
                + "dropshipping products; stock items use your own purchase costs.";
    }
}
