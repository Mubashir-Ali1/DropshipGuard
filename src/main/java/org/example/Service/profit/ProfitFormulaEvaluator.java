package org.example.Service.profit;

import org.example.common.BusinessException;
import org.springframework.context.expression.MapAccessor;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionException;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Evaluates a user-editable profit formula such as {@code salePrice - costOfGoods - ebayFees - shipping}.
 *
 * Only arithmetic (+ - * / and parentheses), numbers and the variables in {@link #VARIABLES} are allowed.
 * Formulas are checked against that whitelist before Spring's expression engine ever sees them,
 * and are then run in a restricted context with no method calls or type access.
 */
@Component
public class ProfitFormulaEvaluator {

    public static final String DEFAULT_FORMULA = "salePrice - costOfGoods - ebayFees - shipping";

    /** Variable name -> description, shown to the user when editing the formula. */
    public static final Map<String, String> VARIABLES;

    static {
        Map<String, String> vars = new LinkedHashMap<>();
        vars.put("salePrice", "Total the buyer paid for the order");
        vars.put("quantity", "Units in the order");
        vars.put("unitCost", "Average cost of one unit (from the batches it came from)");
        vars.put("costOfGoods", "Cost of all units in the order (quantity x unit cost)");
        vars.put("ebayFees", "Marketplace fees for the order");
        vars.put("shipping", "Shipping cost paid by the seller");
        vars.put("clientProfitShare", "Client's profit share percentage, e.g. 30 for 30%");
        VARIABLES = java.util.Collections.unmodifiableMap(vars);
    }

    private static final int MAX_LENGTH = 300;
    private static final Pattern ALLOWED_CHARS = Pattern.compile("^[A-Za-z0-9_+\\-*/().\\s]+$");
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern NUMBER = Pattern.compile("^\\d+(\\.\\d+)?$");

    private final SpelExpressionParser parser = new SpelExpressionParser();
    private final Map<String, Expression> cache = new ConcurrentHashMap<>();

    public static String effectiveFormula(String formula) {
        return formula == null || formula.isBlank() ? DEFAULT_FORMULA : formula.trim();
    }

    /** Throws a 400 BusinessException describing the first problem found. */
    public void validate(String formula) {
        String f = formula == null ? "" : formula.trim();
        if (f.isEmpty()) {
            throw BusinessException.badRequest("Profit formula is empty");
        }
        if (f.length() > MAX_LENGTH) {
            throw BusinessException.badRequest("Profit formula is too long (max " + MAX_LENGTH + " characters)");
        }
        if (!ALLOWED_CHARS.matcher(f).matches()) {
            throw BusinessException.badRequest("Profit formula may only contain variables, numbers, + - * / and parentheses");
        }
        Matcher m = IDENTIFIER.matcher(f);
        while (m.find()) {
            // skip digits glued to a number like 1.5 (identifiers cannot start with a digit, so only letters reach here)
            String name = m.group();
            if (!VARIABLES.containsKey(name)) {
                throw BusinessException.badRequest("Unknown variable '" + name + "'. Allowed: " + String.join(", ", VARIABLES.keySet()));
            }
            int next = skipSpaces(f, m.end());
            if (next < f.length() && (f.charAt(next) == '(' || f.charAt(next) == '.')) {
                throw BusinessException.badRequest("'" + name + "' must be used as a plain value");
            }
            if (m.start() > 0 && f.charAt(m.start() - 1) == '.') {
                throw BusinessException.badRequest("'" + name + "' must be used as a plain value");
            }
        }
        for (String token : f.split("[^0-9.]+")) {
            if (!token.isEmpty() && !NUMBER.matcher(token).matches()) {
                throw BusinessException.badRequest("Invalid number '" + token + "' in profit formula");
            }
        }
        try {
            evaluate(f, sampleInputs());
        } catch (ArithmeticException ex) {
            throw BusinessException.badRequest("Profit formula fails on sample values: " + ex.getMessage());
        }
    }

    /**
     * Evaluates a formula that has passed {@link #validate}. Values are BigDecimal, so money math is exact;
     * the result is rounded to 2 decimal places.
     */
    public BigDecimal evaluate(String formula, ProfitInputs inputs) {
        String f = effectiveFormula(formula);
        Expression expression = cache.computeIfAbsent(f, key -> {
            try {
                return parser.parseExpression(key);
            } catch (ExpressionException ex) {
                throw BusinessException.badRequest("Profit formula is not a valid calculation: " + ex.getSimpleMessage());
            }
        });
        EvaluationContext context = SimpleEvaluationContext.forPropertyAccessors(new MapAccessor()).build();
        Object value;
        try {
            value = expression.getValue(context, inputs.asMap());
        } catch (ExpressionException ex) {
            Throwable cause = ex.getCause();
            if (cause instanceof ArithmeticException arithmetic) {
                throw arithmetic;
            }
            throw BusinessException.badRequest("Profit formula could not be calculated: " + ex.getSimpleMessage());
        }
        if (!(value instanceof Number number)) {
            throw BusinessException.badRequest("Profit formula must produce a number");
        }
        BigDecimal result = number instanceof BigDecimal bd ? bd : new BigDecimal(number.toString());
        return result.setScale(2, RoundingMode.HALF_UP);
    }

    public static ProfitInputs sampleInputs() {
        return new ProfitInputs(new BigDecimal("50.00"), 2, new BigDecimal("12.50"), new BigDecimal("25.00"),
                new BigDecimal("6.50"), new BigDecimal("5.00"), new BigDecimal("30"));
    }

    private static int skipSpaces(String s, int i) {
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }
}
