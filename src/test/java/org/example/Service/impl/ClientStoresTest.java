package org.example.Service.impl;

import org.example.entity.Client;
import org.example.entity.ClientStore;
import org.example.enums.StoreSite;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The stores typed on a client: what is accepted, tidied or refused. */
class ClientStoresTest {

    private static ClientStore typed(String username, StoreSite site) {
        return new ClientStore(username, site, null);
    }

    private static Client client(String id, String name, ClientStore... stores) {
        Client c = new Client();
        c.setId(id);
        c.setClientName(name);
        c.setStores(List.of(stores));
        return c;
    }

    @Test
    void emptyRowsAreDroppedAndNamesTrimmed() {
        ClientStores.Result r = ClientStores.clean(List.of(typed("  bright_toys-uk ", StoreSite.UK), typed("", StoreSite.US),
                typed(null, null)), null);
        assertNull(r.error());
        assertEquals(1, r.stores().size());
        assertEquals("bright_toys-uk", r.stores().get(0).getUsername());
        assertNotNull(r.stores().get(0).getAddedDate());
    }

    @Test
    void nullMeansNoStores() {
        ClientStores.Result r = ClientStores.clean(null, null);
        assertNull(r.error());
        assertTrue(r.stores().isEmpty());
    }

    @Test
    void profileLinkGivesTheUsername() {
        ClientStores.Result r = ClientStores.clean(List.of(typed("https://www.ebay.co.uk/usr/brighttoys?_trksid=1", StoreSite.UK),
                typed("@second.shop", StoreSite.US)), null);
        assertNull(r.error());
        assertEquals("brighttoys", r.stores().get(0).getUsername());
        assertEquals("second.shop", r.stores().get(1).getUsername());
    }

    @Test
    void shopLinksSpacesAndMissingSiteAreRefused() {
        assertTrue(ClientStores.clean(List.of(typed("https://www.ebay.co.uk/str/brighttoysshop", StoreSite.UK)), null).error().contains("shop link"));
        assertTrue(ClientStores.clean(List.of(typed("bright toys", StoreSite.UK)), null).error().contains("isn't a seller username"));
        assertTrue(ClientStores.clean(List.of(typed("a", StoreSite.UK)), null).error().contains("isn't a seller username"));
        assertTrue(ClientStores.clean(List.of(typed("me@mail.com", StoreSite.UK)), null).error().contains("isn't a seller username"));
        assertTrue(ClientStores.clean(List.of(typed("brighttoys", null)), null).error().contains("Choose the site"));
    }

    @Test
    void theSameStoreTwiceIgnoringCapitalsIsRefused() {
        String error = ClientStores.clean(List.of(typed("BrightToys", StoreSite.UK), typed("brighttoys", StoreSite.US)), null).error();
        assertTrue(error.contains("listed twice"));
    }

    @Test
    void atMostTenStores() {
        List<ClientStore> many = new ArrayList<>();
        for (int i = 0; i < ClientStores.MAX_STORES + 1; i++) {
            many.add(typed("shop" + i, StoreSite.UK));
        }
        assertTrue(ClientStores.clean(many, null).error().contains("at most"));
    }

    @Test
    void aStoreAlreadyOnTheClientKeepsItsLinkedDate() {
        LocalDateTime first = LocalDateTime.of(2026, 1, 5, 10, 0);
        ClientStores.Result r = ClientStores.clean(List.of(typed("BRIGHTTOYS", StoreSite.UK)),
                List.of(new ClientStore("brighttoys", StoreSite.UK, first)));
        assertEquals(first, r.stores().get(0).getAddedDate());
        assertEquals("BRIGHTTOYS", r.stores().get(0).getUsername());
    }

    @Test
    void aStoreOfAnotherClientIsAClashButNotItsOwn() {
        List<Client> clients = List.of(
                client("c1", "Bright Toys", typed("brighttoys", StoreSite.UK)),
                client("c2", "Home Deco", typed("homedeco", StoreSite.US)));
        List<ClientStore> mine = List.of(typed("BrightToys", StoreSite.UK));
        assertTrue(ClientStores.clash(mine, "c2", clients).contains("already linked to Bright Toys"));
        assertNull(ClientStores.clash(mine, "c1", clients));
        assertNotNull(ClientStores.clash(mine, null, clients));
        assertNull(ClientStores.clash(List.of(typed("newshop", StoreSite.UK)), null, clients));
    }
}
