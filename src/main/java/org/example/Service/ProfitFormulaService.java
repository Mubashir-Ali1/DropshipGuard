package org.example.Service;

import org.example.common.CommonView;

public interface ProfitFormulaService {
    CommonView getFormula(String zone, String clientId);
    /** Blank formula resets to the default. When recalculateOrders is true, every order of the client is re-priced. */
    CommonView saveFormula(String zone, String clientId, String formula, boolean recalculateOrders);
    CommonView testFormula(String zone, String formula);
}
