package org.example.Util;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

public class StringUtils {
    private StringUtils() {
    }

    private static final DecimalFormat df = new DecimalFormat();
    private static final Double sixty = 60.0;
    public static final String DATE_FORMAT = "yyyy-MM-dd";
    public static final String DATE_FORMAT_NO_SEPARATOR = "yyyyMMdd";
    public static final String DATE_TIME_FORMAT = "yyyy-MM-dd HH:mm:ss";
    public static final String DATE_TIME_FORMAT_AM_PM = "yyyy-MM-dd hh:mm:ss a";

    /**
     * Truncate the string to given length. if string is null or empty then original value is returned.
     *
     * @param value     string to be truncated.
     * @param maxLength max length.
     * @return truncated string.
     */
    public static String truncate(String value, int maxLength) {
        if (!isNullOrEmpty(value) && value.length() > 0) {
            return value.length() > maxLength ? value.substring(0, maxLength) : value;
        }
        return value;
    }

    public static String truncateWithDots(String value, int maxLength) {
        if (!isNullOrEmpty(value) && value.length() > 0) {
            return value.length() > maxLength ? value.substring(0, maxLength).concat("...") : value;
        }
        return value;
    }

    /**
     * Checks given item is null or empty.
     *
     * @param searchItem string to check
     * @return true/false
     */
    public static boolean isSearchItemNullOrEmpty(String searchItem) {
        return searchItem == null || searchItem.isEmpty() || "-1".equals(searchItem);
    }

    /**
     * Utility mehtod to check if the string is a number or not.
     *
     * @param value String value
     * @return boolean
     */
    public static boolean isLong(String value) {
        try {
            if (value == null) {
                return false;
            }
            Long.parseLong(value.trim());
        } catch (NumberFormatException nfe) {
            return false;
        }
        return true;
    }

    /**
     * Converts String to the List delimited by the parameter.
     *
     * @param str       the str
     * @param delimiter the delimiter
     * @return the list
     */
    public static List<String> convertStringToList(String str, String delimiter) {
        List<String> items = new ArrayList<>();
        if (!isNullOrEmpty(str) && !str.isEmpty()) {
            items = Arrays.asList(str.split("\\s*" + delimiter + "\\s*"));
        }
        return items;
    }

    /** Spaces, quotes and separators that come along when an order number is copied from eBay, Excel or a CSV. */
    private static final java.util.regex.Pattern ORDER_NUMBER_EDGES =
            java.util.regex.Pattern.compile("^[\\s\\u00A0\\u200B\\uFEFF\"'`\u2018\u2019\u201C\u201D,;]+|[\\s\\u00A0\\u200B\\uFEFF\"'`\u2018\u2019\u201C\u201D,;]+$");

    /**
     * Cleans a pasted order number: drops spaces, quotes, commas and semicolons at the start and end,
     * e.g. <code>"" 12-15459-86883"",</code> becomes <code>12-15459-86883</code>. Characters in the middle are kept.
     *
     * @param value the typed or pasted value
     * @return the cleaned value, or null when the value was null
     */
    public static String cleanOrderNumber(String value) {
        return value == null ? null : ORDER_NUMBER_EDGES.matcher(value).replaceAll("");
    }

    /**
     * Check if string is null or empty.
     *
     * @param value the value
     * @return true, if is null or empty
     */
    public static boolean isNullOrEmpty(String value) {
        return value == null || value.trim().isEmpty();
    }

    /**
     * Check if the object is null or empty.
     *
     * @param value the value
     * @return true, if is null or empty
     */
    public static boolean isNullOrEmpty(Object value) {
        return value == null || value.toString().trim().isEmpty();
    }

    /**
     * Evaluate the BigDecimal and return the empty string.
     *
     * @param value BigDecimal instance
     * @return String value of the big decimal or empty string
     */
    public static String getBigDecimalStringValue(BigDecimal value) {
        return null != value ? value.toString() : "";
    }

    /**
     * Validate string length.
     *
     * @param value  String value
     * @param length maximum allowed length.
     * @return true if length is less than equal to the defined length.
     */
    public static boolean tooLong(String value, int length) {
        return value.trim().length() > length;
    }

    /**
     * Check if string is null or empty.
     *
     * @param value  the value
     * @param length the length
     * @return true, if is too long
     */
    public static boolean isTooLong(String value, int length) {
        return value.trim().length() > length;
    }

    /**
     * Generate the comma separated list.
     *
     * @param stringCollection collection of strings
     * @return comma separated concatenation of input strings
     */
    public static String getCommaSeparatedString(Collection<String> stringCollection) {
        StringBuilder result = new StringBuilder();
        for (String string : stringCollection) {
            result.append(string);
            result.append(", ");
        }
        return result.length() > 0 ? result.substring(0, result.length() - 2) : "";
    }

    public static String getJsonString(String name, String value) {
        return String.format("{\"%s\":\"%s\"}", name, value);
    }

    public static boolean isEmpty(String string) {
        if (string == null)
            return true;
        else return string.trim().equals("");

    }

    public static boolean isEmpty(Integer string) {
        if (string == null)
            return true;
        else if (string == 0)
            return true;
        else
            return false;

    }

    public static boolean isNotEmpty(String string) {
        return !(isEmpty(string));
    }

    public static boolean isNotEmptyAndGreaterThanZero(Integer string) {
        return !(isEmpty(string));
    }

    public static boolean notBlank(String string) {
        return string != null && !string.isEmpty() && !string.equalsIgnoreCase("null");
    }

    public static String formatString(String str) {
        SimpleDateFormat fromUser = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss");
        SimpleDateFormat myFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        String reformattedStr = "";
        try {

            reformattedStr = myFormat.format(fromUser.parse(str));
        } catch (ParseException e) {
            e.printStackTrace();
        }
        return reformattedStr;
    }

    public static String formatString(String str, String format) {
        SimpleDateFormat fromUser = new SimpleDateFormat(format);
        SimpleDateFormat myFormat = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        String reformattedStr = "";
        try {

            reformattedStr = myFormat.format(fromUser.parse(str));
        } catch (ParseException e) {
            e.printStackTrace();
        }
        return reformattedStr;
    }

    public static String localdateFormatString(String str, String format) {
        SimpleDateFormat fromUser = new SimpleDateFormat(format);
        SimpleDateFormat myFormat = new SimpleDateFormat("yyyy-MM-dd");
        String reformattedStr = "";
        try {

            reformattedStr = myFormat.format(fromUser.parse(str));
        } catch (ParseException e) {
            e.printStackTrace();
        }
        return reformattedStr;
    }

    public static void main(String[] args) {
        String strWithSpaces = "Hello World!";
        String strWithoutSpaces = strWithSpaces.replaceAll("\\s", "");
        System.out.println("String with spaces: " + strWithSpaces);
        System.out.println("String without spaces: " + strWithoutSpaces);
    }
}
