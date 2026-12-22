package org.example.config.access;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a team member may do or see. A VA groups these into roles (My team → Roles) and gives each member one role.
 * A VA and the owner can always do everything in their own business; these only limit team members.
 *
 * <p>Each endpoint names the permissions it needs with {@link Needs} (any one of them is enough). Some only decide
 * what a member sees (profit, costs, the client agreement, contact details): those hide numbers in the answers.
 *
 * <p>Some permissions need others ({@link #needs()}): adding orders is no use without seeing them, and the profit
 * formula contains the profit share. Saving a role adds the needed ones.
 */
public enum Perm {

    /** Not a choice: any signed-in team member may call the endpoint (their own settings, signing out…). */
    ANYONE(null, null, null),

    DROP_VIEW(Area.DROPSHIPPING, "See orders & dashboard", "Dropshipping orders, saved products and the dashboard."),
    DROP_ADD(Area.DROPSHIPPING, "Add orders", "Record new dropshipping orders."),
    DROP_EDIT(Area.DROPSHIPPING, "Edit orders", "Change orders and their status (shipped, delivered…)."),
    DROP_DELETE(Area.DROPSHIPPING, "Delete orders", "Remove dropshipping orders."),
    DROP_REFUNDS(Area.DROPSHIPPING, "Refunds & supplier claims", "Record buyer refunds and money back from the supplier."),
    DROP_PRODUCTS(Area.DROPSHIPPING, "Saved products", "Add, change and delete saved products."),
    PRICE_TRACKER(Area.DROPSHIPPING, "Price tracker", "Track AliExpress prices and stock for a client."),
    DROP_COSTS(Area.DROPSHIPPING, "Item costs", "See and type what each order's item cost you (e.g. the AliExpress price), and supplier claims. "
            + "Without it, a new order takes the product's last cost."),

    STOCK_VIEW(Area.STOCK, "See stock & orders", "Stock orders, stock levels, purchases, reorder ideas and the dashboard."),
    STOCK_ADD(Area.STOCK, "Add orders", "Record new stock orders."),
    STOCK_EDIT(Area.STOCK, "Edit orders", "Change stock orders and their status."),
    STOCK_DELETE(Area.STOCK, "Delete orders", "Remove stock orders."),
    STOCK_REFUNDS(Area.STOCK, "Refunds & returns", "Record refunds and returned stock."),
    PURCHASES(Area.STOCK, "Purchases", "Create, change, receive and delete purchases from suppliers."),
    ITEMS(Area.STOCK, "Items & stock levels", "Add and change items and their stock batches."),
    REORDER(Area.STOCK, "Reorder settings", "Change lead times and reorder levels."),
    STOCK_COSTS(Area.STOCK, "Stock costs", "Purchase prices, unit costs, cost of goods on stock orders, stock value and payback."),

    SEE_PROFIT(Area.MONEY, "Profit, margins & ROI", "Profit on each order, margins, ROI and profit totals."),
    /**
     * Not a choice: every cost together (dropshipping and stock), for figures that mix both (client page, all clients,
     * ROI on everything). A role has it when it has {@link #DROP_COSTS} and {@link #STOCK_COSTS}. Roles saved before
     * the split had this one; they get both.
     */
    SEE_COSTS(null, "All costs", "Dropshipping and stock costs together."),
    SEE_AGREEMENT(Area.MONEY, "Client agreement", "The profit share with the client (e.g. 60% / 40%), your share and the client's profit."),

    CLIENT_CONTACT(Area.CLIENTS, "Contact details", "The client's email address and phone number."),
    CLIENT_SETTINGS(Area.CLIENTS, "Client settings", "Change a client's details, goals and ROI target."),
    PROFIT_FORMULA(Area.CLIENTS, "Profit formula", "See and change how profit is worked out for a client."),

    EXPORT(Area.OUTPUT, "Excel export", "Download orders as an Excel sheet and change its layout."),
    REPORTS(Area.OUTPUT, "Client reports", "Open the client reports and write their notes.");

    /** Groups shown in the role editor, in this order. */
    public enum Area {
        DROPSHIPPING("Dropshipping"),
        STOCK("Stock"),
        MONEY("Numbers they can see"),
        CLIENTS("Clients"),
        OUTPUT("Reports & export");

        public final String label;

        Area(String label) {
            this.label = label;
        }
    }

    public final Area area;
    public final String label;
    public final String hint;

    Perm(Area area, String label, String hint) {
        this.area = area;
        this.label = label;
        this.hint = hint;
    }

    private static final Map<Perm, List<Perm>> NEEDS = Map.ofEntries(
            Map.entry(DROP_ADD, List.of(DROP_VIEW)), Map.entry(DROP_EDIT, List.of(DROP_VIEW)),
            Map.entry(DROP_DELETE, List.of(DROP_VIEW)), Map.entry(DROP_REFUNDS, List.of(DROP_VIEW)),
            Map.entry(DROP_PRODUCTS, List.of(DROP_VIEW)),
            Map.entry(STOCK_ADD, List.of(STOCK_VIEW)), Map.entry(STOCK_EDIT, List.of(STOCK_VIEW)),
            Map.entry(STOCK_DELETE, List.of(STOCK_VIEW)), Map.entry(STOCK_REFUNDS, List.of(STOCK_VIEW)),
            Map.entry(REORDER, List.of(STOCK_VIEW)),
            // Buying stock and keeping batches means typing what things cost.
            Map.entry(PURCHASES, List.of(STOCK_VIEW, STOCK_COSTS)), Map.entry(ITEMS, List.of(STOCK_VIEW, STOCK_COSTS)),
            Map.entry(DROP_COSTS, List.of(DROP_VIEW)), Map.entry(STOCK_COSTS, List.of(STOCK_VIEW)),
            // The formula contains the profit share and works on the costs; the agreement shows the client's profit.
            Map.entry(PROFIT_FORMULA, List.of(SEE_AGREEMENT, DROP_COSTS, STOCK_COSTS)), Map.entry(SEE_AGREEMENT, List.of(SEE_PROFIT)));

    /** Every role must let the member open at least one of these (otherwise there is no page for them). */
    public static final Set<Perm> PAGES = EnumSet.of(DROP_VIEW, STOCK_VIEW, PRICE_TRACKER);

    /** The permissions this one can't work without (directly), or none. */
    public List<Perm> needs() {
        return NEEDS.getOrDefault(this, List.of());
    }

    /** "Dropshipping › Delete orders": names the permission on its own (in messages). */
    public String fullLabel() {
        return area == null ? name() : area.label + " › " + label;
    }

    /** The permissions a VA can choose (all but {@link #ANYONE} and {@link #SEE_COSTS}). */
    public static List<Perm> choosable() {
        return java.util.Arrays.stream(values()).filter(p -> p != ANYONE && p != SEE_COSTS).toList();
    }

    /** {@link #SEE_COSTS} (from a role saved before the split) stands for both kinds of cost. */
    public static Set<Perm> expand(Collection<Perm> perms) {
        Set<Perm> out = EnumSet.noneOf(Perm.class);
        for (Perm p : perms) {
            if (p == SEE_COSTS) {
                out.add(DROP_COSTS);
                out.add(STOCK_COSTS);
            } else if (p != null) {
                out.add(p);
            }
        }
        return out;
    }

    /** The given permissions plus everything they need. */
    public static Set<Perm> withNeeds(Collection<Perm> chosen) {
        Set<Perm> out = EnumSet.noneOf(Perm.class);
        java.util.Deque<Perm> todo = new java.util.ArrayDeque<>(expand(chosen));
        while (!todo.isEmpty()) {
            Perm q = todo.pop();
            if (q != null && out.add(q)) {
                todo.addAll(q.needs()); // DROP_ADD → DROP_VIEW, PROFIT_FORMULA → SEE_AGREEMENT → SEE_PROFIT
            }
        }
        out.remove(ANYONE);
        return out;
    }

    /** The permission with this key, or null when there is none (or it is {@link #ANYONE}). */
    public static Perm parse(String key) {
        if (key == null) {
            return null;
        }
        try {
            Perm p = valueOf(key.trim());
            return p == ANYONE ? null : p;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
