package org.example.Service;

import org.example.bean.requests.AddClientReqParam;
import org.example.common.CommonView;

public interface ClientService {
    CommonView createClient(String zone, AddClientReqParam addClientReqParam);
    CommonView getClientById(String zone, String clientId);
    CommonView getAllClients(String zone, String userId);
    CommonView updateClient(String zone, String clientId, AddClientReqParam addClientReqParam);
    CommonView deleteClient(String zone, String clientId);
}
