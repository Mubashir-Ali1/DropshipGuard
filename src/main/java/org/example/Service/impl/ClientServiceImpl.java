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
        client.setCreatedDate(LocalDateTime.now());

        Client saved = clientRepository.save(client);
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

        // The owner never changes through an edit (a missing or different userId in the request is ignored).
        String ownerId = isNullOrEmpty(client.getUserId()) ? blankToNull(req.getUserId()) : client.getUserId();
        if (ownerId != null) {
            for (Client other : clientRepository.findByUserId(ownerId)) {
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

        Client updated = clientRepository.save(client);
        return new CommonView(200, "Client updated successfully", updated);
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
        clientRepository.deleteById(clientId);
        dropshipProfitFormulaService.deleteForClient(clientId);
        clientSheetService.deleteForClient(clientId);
        dropshipDataService.deleteForClient(clientId);
        preferencesService.deleteForClient(clientId);
        addOrderDraftService.deleteForClient(clientId);
        return new CommonView(200, "Client deleted successfully");
    }
}
