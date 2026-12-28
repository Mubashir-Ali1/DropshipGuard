package org.example.Service.impl;

import lombok.RequiredArgsConstructor;
import org.example.Service.ClientService;
import org.example.Service.clientsheet.ClientSheetService;
import org.example.Service.dropship.DropshipDataService;
import org.example.Service.preferences.PreferencesService;
import org.example.Service.today.AddOrderDraftService;
import org.example.Service.dropship.DropshipProfitFormulaService;
import org.example.bean.requests.AddClientReqParam;
import org.example.common.CommonView;
import org.example.config.access.HiddenFieldsModule;
import org.example.config.access.Perm;
import org.example.entity.Client;
import org.example.repository.ClientRepository;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.example.Util.StringUtils.isNullOrEmpty;

@Service
@RequiredArgsConstructor
public class ClientServiceImpl implements ClientService {

    private final ClientRepository clientRepository;
    private final DropshipProfitFormulaService dropshipProfitFormulaService;
    private final ClientSheetService clientSheetService;
    private final DropshipDataService dropshipDataService;
    private final PreferencesService preferencesService;
    private final AddOrderDraftService addOrderDraftService;
    private final org.springframework.data.mongodb.core.MongoTemplate mongo;
    private final org.example.Service.team.ActivityService activity;

    @Override
    public CommonView createClient(String zone, AddClientReqParam req) {
        if (clientRepository.existsByClientEmail(req.getClientEmail())) {
            return new CommonView(409, "Client with this email already exists");
        }

        Client client = new Client();
        client.setUserId(req.getUserId());
        client.setClientName(req.getClientName());
        client.setClientEmail(req.getClientEmail());
        client.setClientPhone(req.getClientPhone());
        client.setClientCountry(req.getClientCountry());
        client.setClientState(req.getClientState());
        client.setClientCity(req.getClientCity());
        client.setClientCurrency(req.getClientCurrency());
        client.setClientProfitShare(req.getClientProfitShare());
        client.setScheduleEmailTime(req.getScheduleEmailTime());
        String roiError = roiTargetError(req.getRoiTarget());
        if (roiError != null) {
            return new CommonView(400, roiError);
        }
        client.setRoiTarget(req.getRoiTarget() == null ? Client.DEFAULT_ROI_TARGET : req.getRoiTarget());
        ClientStores.Result stores = ClientStores.clean(req.getStores(), null);
        if (stores.error() != null) {
            return new CommonView(400, stores.error());
        }
        if (!stores.stores().isEmpty() && !isNullOrEmpty(req.getUserId())) {
            String clash = ClientStores.clash(stores.stores(), null, clientRepository.findByUserId(req.getUserId()));
            if (clash != null) {
                return new CommonView(409, clash);
            }
        }
        client.setStores(stores.stores());
        String sellerError = ClientSellerSettings.apply(client, req, java.time.LocalDate.now());
        if (sellerError != null) {
            return new CommonView(400, sellerError);
        }
        client.setCreatedDate(LocalDateTime.now());

        Client saved = clientRepository.save(client);
        activity.record(saved.getId(), org.example.Service.team.ActivityService.CLIENTS, "ADDED", "Added client " + saved.getClientName(), saved.getId());
        return new CommonView(200, "Client created successfully", saved);
    }

    /** A ROI target is a whole percent from 1 to 1000; null means "keep the current one". */
    private static String roiTargetError(Integer roiTarget) {
        if (roiTarget != null && (roiTarget < 1 || roiTarget > Client.MAX_ROI_TARGET)) {
            return "ROI target must be between 1 and " + Client.MAX_ROI_TARGET + "%";
        }
        return null;
    }

    @Override
    public CommonView getClientById(String zone, String clientId) {
        Optional<Client> client = clientRepository.findById(clientId);
        if (client.isEmpty()) {
            return new CommonView(404, "Client not found");
        }
        return new CommonView(200, "Client fetched successfully", client.get());
    }

    @Override
    public CommonView getAllClients(String zone, String userId) {
        List<Client> clients;
        if(!isNullOrEmpty(userId)) {
            clients = clientRepository.findByUserId(userId);
        } else {
            clients = clientRepository.findAll();
        }

        return new CommonView(200, "Clients fetched successfully", clients);
    }

    /**
     * A team member's role may hide the client's contact details or the profit share: their form comes back with
     * those empty, which must not clear (or change) them.
     */
    static void keepHidden(Client client, AddClientReqParam req) {
        if (HiddenFieldsModule.hiddenFromCaller(Perm.CLIENT_CONTACT)) {
            req.setClientEmail(client.getClientEmail());
            req.setClientPhone(client.getClientPhone());
        }
        if (HiddenFieldsModule.hiddenFromCaller(Perm.SEE_AGREEMENT)) {
            req.setClientProfitShare(client.getClientProfitShare());
        }
        if (HiddenFieldsModule.hiddenFromCaller(Perm.SEE_COSTS)) {
            req.setMonthlyAdsCost(null);
        }
    }

    @Override
    public CommonView updateClient(String zone, String clientId, AddClientReqParam req) {
        if (isNullOrEmpty(clientId) || req == null) {
            return new CommonView(400, "Client and its details are required");
        }
        Optional<Client> existing = clientRepository.findById(clientId.trim());
        if (existing.isEmpty()) {
            return new CommonView(404, "This client no longer exists. It may have been deleted.");
        }
        Client client = existing.get();
        java.util.Map<String, String> before = snapshot(client);
        keepHidden(client, req);

        String name = clean(req.getClientName());
        String email = clean(req.getClientEmail());
        if (name.isEmpty()) {
            return new CommonView(400, "Client name is required");
        }
        if (name.length() > MAX_NAME) {
            return new CommonView(400, "Client name can be at most " + MAX_NAME + " characters");
        }
        if (email.isEmpty() || email.length() > MAX_EMAIL || !EMAIL.matcher(email).matches()) {
            return new CommonView(400, "A valid client email is required");
        }
        if (req.getClientProfitShare() < 0 || req.getClientProfitShare() > 100) {
            return new CommonView(400, "Profit share must be between 0 and 100%");
        }
        String roiError = roiTargetError(req.getRoiTarget());
        if (roiError != null) {
            return new CommonView(400, roiError);
        }

        // Stores: null = an older form that doesn't send them, so they stay as they are.
        List<org.example.entity.ClientStore> stores = client.getStores();
        if (req.getStores() != null) {
            ClientStores.Result cleaned = ClientStores.clean(req.getStores(), client.getStores());
            if (cleaned.error() != null) {
                return new CommonView(400, cleaned.error());
            }
            stores = cleaned.stores();
        }

        // The owner never changes through an edit (a missing or different userId in the request is ignored).
        String ownerId = isNullOrEmpty(client.getUserId()) ? blankToNull(req.getUserId()) : client.getUserId();
        if (ownerId != null) {
            List<Client> othersOfTheVa = clientRepository.findByUserId(ownerId);
            if (req.getStores() != null && stores != null && !stores.isEmpty()) {
                String clash = ClientStores.clash(stores, client.getId(), othersOfTheVa);
                if (clash != null) {
                    return new CommonView(409, clash);
                }
            }
            for (Client other : othersOfTheVa) {
                if (other.getId() == null || other.getId().equals(client.getId())) {
                    continue;
                }
                if (other.getClientName() != null && other.getClientName().trim().equalsIgnoreCase(name)) {
                    return new CommonView(409, "Another client is already called \"" + name + "\"");
                }
                if (other.getClientEmail() != null && other.getClientEmail().trim().equalsIgnoreCase(email)) {
                    return new CommonView(409, "Another client already uses " + email);
                }
            }
        }
        // Emails are unique across all users (same rule as when a client is created).
        boolean emailChanged = client.getClientEmail() == null || !client.getClientEmail().trim().equalsIgnoreCase(email);
        if (emailChanged && clientRepository.existsByClientEmail(email)) {
            return new CommonView(409, "Another client already uses " + email);
        }

        client.setClientName(name);
        client.setUserId(ownerId);
        client.setClientEmail(email);
        client.setClientPhone(clean(req.getClientPhone()));
        client.setClientCountry(clean(req.getClientCountry()));
        client.setClientState(clean(req.getClientState()));
        client.setClientCity(clean(req.getClientCity()));
        String currency = clean(req.getClientCurrency()).toUpperCase(Locale.ROOT);
        client.setClientCurrency(currency.isEmpty() ? client.getClientCurrency() : currency);
        client.setClientProfitShare(req.getClientProfitShare());
        client.setScheduleEmailTime(req.getScheduleEmailTime());
        if (req.getRoiTarget() != null) {
            client.setRoiTarget(req.getRoiTarget());
        }
        client.setStores(stores);
        String sellerError = ClientSellerSettings.apply(client, req, java.time.LocalDate.now());
        if (sellerError != null) {
            return new CommonView(400, sellerError);
        }

        Client updated = clientRepository.save(client);
        var changes = org.example.Service.team.ActivityService.diff(before, snapshot(updated));
        if (!changes.isEmpty()) {
            activity.record(updated.getId(), org.example.Service.team.ActivityService.CLIENTS, "CHANGED", "Changed client " + updated.getClientName(),
                    changes, updated.getId());
        }
        return new CommonView(200, "Client updated successfully", updated);
    }

    /** The client's details as the activity log shows them. */
    static java.util.Map<String, String> snapshot(Client c) {
        return org.example.Service.team.ActivityService.fields(c.getClientCurrency())
                .text("Name", c.getClientName())
                .text("Email", c.getClientEmail())
                .text("Phone", c.getClientPhone())
                .text("Country", c.getClientCountry())
                .text("State", c.getClientState())
                .text("City", c.getClientCity())
                .text("Currency", c.getClientCurrency())
                .text("Client's profit share", c.getClientProfitShare() + "%")
                .text("ROI target", c.getRoiTarget() == null ? null : c.getRoiTarget() + "%")
                .text("Stores", ClientStores.describe(c.getStores()))
                .text("Seller type", c.getSellerType() == null ? null : c.getSellerType() == org.example.enums.SellerType.BUSINESS ? "Business" : "Private")
                .text("VAT", vatText(c))
                .map();
    }

    private static String vatText(Client c) {
        if (c.getVatMode() == null || c.getVatMode() == org.example.enums.VatMode.NONE) {
            return c.getVatMode() == null ? null : "Not registered";
        }
        String what = c.getVatMode() == org.example.enums.VatMode.STANDARD ? "Standard 20%"
                : "Flat rate " + (c.getVatRate() == null ? "?" : c.getVatRate().stripTrailingZeros().toPlainString()) + "%";
        return c.getVatFrom() == null ? what : what + " from " + c.getVatFrom();
    }

    private static final int MAX_NAME = 80;
    private static final int MAX_EMAIL = 120;
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private static String clean(String s) {
        return s == null ? "" : s.trim();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    @Override
    public CommonView deleteClient(String zone, String clientId) {
        if (!clientRepository.existsById(clientId)) {
            return new CommonView(404, "Client not found");
        }
        String name = clientRepository.findById(clientId).map(Client::getClientName).orElse("");
        activity.record(clientId, org.example.Service.team.ActivityService.CLIENTS, "DELETED", "Deleted client " + name, clientId);
        clientRepository.deleteById(clientId);
        // Its deleted orders can't come back without it.
        mongo.remove(org.springframework.data.mongodb.core.query.Query.query(
                org.springframework.data.mongodb.core.query.Criteria.where("clientId").is(clientId)), org.example.entity.TrashItem.class);
        dropshipProfitFormulaService.deleteForClient(clientId);
        clientSheetService.deleteForClient(clientId);
        dropshipDataService.deleteForClient(clientId);
        preferencesService.deleteForClient(clientId);
        addOrderDraftService.deleteForClient(clientId);
        // Team members who worked on it no longer list it.
        mongo.updateMulti(org.springframework.data.mongodb.core.query.Query.query(
                        org.springframework.data.mongodb.core.query.Criteria.where("clientIds").is(clientId)),
                new org.springframework.data.mongodb.core.query.Update().pull("clientIds", clientId),
                org.example.entity.Users.class);
        return new CommonView(200, "Client deleted successfully");
    }
}
