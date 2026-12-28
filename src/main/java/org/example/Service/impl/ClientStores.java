package org.example.Service.impl;

import org.example.entity.Client;
import org.example.entity.ClientStore;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Checks and tidies the stores typed on a client (seller usernames the order capture extension recognises). */
public final class ClientStores {

    static final int MAX_STORES = 10;
    /** Letters, numbers and . _ - * ; starts with a letter or number; 2 to 64 characters. */
    private static final Pattern USERNAME = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._*\\-]{1,63}$");
    /** A pasted profile link: .../usr/{username}. */
    private static final Pattern PROFILE_LINK = Pattern.compile("(?i)/usr/([^/?#\\s]+)");

    private ClientStores() {
    }

    /** The tidied list, or the reason it can't be saved. */
    public record Result(List<ClientStore> stores, String error) {
        static Result fail(String error) {
            return new Result(null, error);
        }
    }

    /** How usernames are compared: no capitals, no spaces around. */
    public static String key(String username) {
        return username == null ? "" : username.trim().toLowerCase(Locale.ROOT);
    }

    /** A username typed as-is, or taken from a pasted profile link. */
    public static String usernameOf(String typed) {
        String s = typed == null ? "" : typed.trim();
        Matcher m = PROFILE_LINK.matcher(s);
        if (m.find()) {
            s = m.group(1);
        }
        return s.startsWith("@") ? s.substring(1).trim() : s;
    }

    /**
     * Checks the typed stores. Empty rows are dropped; a store already on the client keeps its first linked date.
     *
     * @param typed    what the form sent
     * @param previous what the client had (null for a new client)
     */
    public static Result clean(List<ClientStore> typed, List<ClientStore> previous) {
        List<ClientStore> out = new ArrayList<>();
        if (typed == null) {
            return new Result(out, null);
        }
        Set<String> seen = new HashSet<>();
        for (ClientStore in : typed) {
            if (in == null) {
                continue;
            }
            String raw = in.getUsername() == null ? "" : in.getUsername().trim();
            if (raw.isEmpty()) {
                continue;
            }
            if (raw.toLowerCase(Locale.ROOT).contains("/str/")) {
                return Result.fail("\"" + raw + "\" is a shop link. Enter the seller username instead (shown at the top of Seller Hub).");
            }
            String name = usernameOf(raw);
            if (!USERNAME.matcher(name).matches()) {
                return Result.fail("\"" + name + "\" isn't a seller username. Use 2 to 64 letters, numbers or . _ - * with no spaces.");
            }
            if (in.getSite() == null) {
                return Result.fail("Choose the site (UK or US) for store " + name + ".");
            }
            if (!seen.add(key(name))) {
                return Result.fail("Store " + name + " is listed twice.");
            }
            LocalDateTime added = previous == null ? null : previous.stream()
                    .filter(p -> p != null && key(p.getUsername()).equals(key(name)))
                    .map(ClientStore::getAddedDate).filter(java.util.Objects::nonNull).findFirst().orElse(null);
            out.add(new ClientStore(name, in.getSite(), added == null ? LocalDateTime.now() : added));
        }
        if (out.size() > MAX_STORES) {
            return Result.fail("A client can have at most " + MAX_STORES + " stores.");
        }
        return new Result(out, null);
    }

    /** The first of the stores already linked to another of the VA's clients, as a message; null when none is. */
    static String clash(List<ClientStore> stores, String clientId, List<Client> othersOfTheVa) {
        for (ClientStore s : stores) {
            for (Client other : othersOfTheVa) {
                if (other.getId() == null || other.getId().equals(clientId) || other.getStores() == null) {
                    continue;
                }
                boolean taken = other.getStores().stream().anyMatch(o -> o != null && key(o.getUsername()).equals(key(s.getUsername())));
                if (taken) {
                    return "Store " + s.getUsername() + " is already linked to " + other.getClientName()
                            + ". A store can belong to one client only.";
                }
            }
        }
        return null;
    }

    /** "shop_uk (UK), shop_us (US)" for the activity log. */
    static String describe(List<ClientStore> stores) {
        if (stores == null || stores.isEmpty()) {
            return null;
        }
        return String.join(", ", stores.stream().map(s -> s.getUsername() + " (" + s.getSite() + ")").toList());
    }
}
