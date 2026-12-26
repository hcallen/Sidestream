package app.rewind;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Gross amounts printed by YouTube, grouped by displayed currency. Never infer a payout or exchange rate. */
final class PaidChat {
    private static final Pattern PRICE = Pattern.compile("([^0-9]*)([0-9][0-9.,]*)([^0-9]*)"),
            BLANKS = Pattern.compile("[\\s\\p{Z}\\p{Cf}]"), GROUPED = Pattern.compile("[0-9]+|[0-9]{1,3}([,.])[0-9]{3}(?:\\1[0-9]{3})*");
    private final Map<String, BigDecimal> totals = new TreeMap<>();

    // A seek or reconnect can recreate the same paid card with a new DOM element.
    private final Seen recentIds = new Seen(4096);

    boolean first(String id) {
        return recentIds.first(id);
    }

    JSONArray ids() { return new JSONArray(recentIds.ids()); }

    void restoreIds(JSONArray ids) {
        if (ids != null) for (int i = 0; i < ids.length(); i++) first(ids.optString(i));
    }

    void clear() {
        totals.clear();
        recentIds.clear();
    }

    private static String currency(String token) {
        switch (token) {
            case "US$": return "USD";
            case "CA$": return "CAD";
            case "A$": case "AU$": return "AUD";
            case "HK$": return "HKD";
            case "NZ$": return "NZD";
            case "NT$": return "TWD";
            case "MX$": return "MXN";
            case "R$": return "BRL";
            case "€": return "EUR";
            case "£": return "GBP";
            case "₹": return "INR";
            case "₩": return "KRW";
            case "₱": return "PHP";
            case "฿": return "THB";
            case "₫": return "VND";
            case "₺": return "TRY";
            case "₪": return "ILS";
            case "$": case "¥": return token; // retain an unqualified symbol as its own bucket
            default:
                if (token.length() != 3) return "";
                try {
                    return Currency.getInstance(token).getCurrencyCode();
                } catch (IllegalArgumentException ignored) {
                    return "";
                }
        }
    }

    /** How many decimals an amount can have: three in Kuwaiti dinars and a few others ("KWD 1.500" is one and a half), else two. */
    private static int decimals(String code) {
        return code.length() == 3 ? Math.max(2, Currency.getInstance(code).getDefaultFractionDigits()) : 2;
    }

    boolean add(String price) {
        if (price == null || price.length() > 64) return false;
        Matcher m = PRICE.matcher(BLANKS.matcher(price).replaceAll(""));
        if (!m.matches() || (!m.group(1).isEmpty() && !m.group(3).isEmpty())) return false;
        String code = currency(m.group(1) + m.group(3));
        if (code.isEmpty()) return false;
        String digits = m.group(2);
        int split = Math.max(digits.lastIndexOf(','), digits.lastIndexOf('.'));
        String fraction = "";
        if (split >= 0 && digits.length() - split <= 1 + decimals(code)) {
            fraction = digits.substring(split + 1);
            if (fraction.isEmpty()) return false;
            char decimal = digits.charAt(split);
            digits = digits.substring(0, split);
            if (digits.indexOf(decimal) >= 0) return false;
        }
        if (!GROUPED.matcher(digits).matches()) return false;
        BigDecimal value = new BigDecimal(digits.replace(",", "").replace(".", "") + "." + fraction);
        if (value.signum() <= 0 || value.precision() > 14) return false;
        totals.merge(code, value, BigDecimal::add);
        return true;
    }

    JSONObject json() throws JSONException {
        JSONObject out = new JSONObject();
        for (Map.Entry<String, BigDecimal> e : totals.entrySet()) out.put(e.getKey(), e.getValue());
        return out;
    }

    void merge(JSONObject amounts) {
        if (amounts == null) return;
        for (java.util.Iterator<String> it = amounts.keys(); it.hasNext(); ) {
            String key = it.next();
            try {
                totals.merge(key, new BigDecimal(amounts.optString(key)), BigDecimal::add);
            } catch (NumberFormatException ignored) {
            }
        }
    }

    /** The amounts so far, by currency. */
    Map<String, BigDecimal> totals() {
        return java.util.Collections.unmodifiableMap(totals);
    }
}
