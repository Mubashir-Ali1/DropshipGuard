package org.example.entity;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.example.enums.StoreSite;

import java.time.LocalDateTime;

/**
 * A seller account a client sells from, kept on the client. The order capture extension reads the seller username
 * from the Seller Hub page and finds the client by it, so a store belongs to one client only (per VA business).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ClientStore {
    /** The seller username (account ID) exactly as the user typed it; matching ignores capitals. */
    private String username;
    private StoreSite site;
    /** When it was first linked to the client. */
    private LocalDateTime addedDate;
}
