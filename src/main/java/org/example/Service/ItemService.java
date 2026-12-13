package org.example.Service;

import org.example.bean.requests.AddItemReqParam;
import org.example.common.CommonView;

public interface ItemService {
    CommonView createItem(String zone, AddItemReqParam addItemReqParam);
    CommonView getItemById(String zone, String itemId);
    CommonView getAllItems(String zone);
    CommonView updateItem(String zone, String itemId, AddItemReqParam addItemReqParam);
    CommonView deleteItem(String zone, String itemId);
    CommonView getItemsByClientId(String zone, String clientId);
}
