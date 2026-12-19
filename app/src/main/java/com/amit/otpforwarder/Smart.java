package com.amit.otpforwarder;

import android.util.Patterns;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Finds things in a message you can act on with one tap: tracking/order IDs, phone numbers, links, addresses, emails. */
final class Smart {
    private Smart() {}

    static final int COPY = 0, CALL = 1, LINK = 2, MAP = 3, EMAIL = 4;

    static final class Action {
        final int kind;
        final String label, value;
        Action(int kind, String label, String value) { this.kind = kind; this.label = label; this.value = value; }
    }

    private static final Pattern TRACKING = Pattern.compile(
            "(?i)\\b(tracking|awb|consignment|shipment|docket|order|pnr|booking|ticket|ref(?:erence)?|utr|txn|transaction|complaint|sr)"
                    + "\\s*(?:id|no\\.?|number|num|#|code)?\\s*(?:is|:|-|#)?\\s*([A-Z0-9][A-Z0-9-]{4,24})\\b");
    private static final Pattern ADDRESS = Pattern.compile(
            "(?i)\\b(?:address|addr|location|venue|deliver(?:ed|y)? (?:to|at))\\s*[:\\-]?\\s*([^\\n]{10,140}?)(?=\\.\\s|\\n|$)");
    private static final Pattern MAP_LINK = Pattern.compile("(?i)(maps\\.google|goo\\.gl/maps|maps\\.app\\.goo\\.gl|google\\.com/maps)");

    static List<Action> find(String body, String otpCode) {
        List<Action> out = new ArrayList<>();
        if (body == null || body.isEmpty()) return out;
        Matcher t = TRACKING.matcher(body);
        while (t.find() && out.size() < 2) {
            String id = t.group(2);
            if (!id.matches(".*\\d.*") || id.equals(otpCode)) continue;
            String kind = t.group(1).toLowerCase();
            String name = kind.startsWith("pnr") ? "PNR" : kind.startsWith("order") ? "order ID"
                    : kind.matches("tracking|awb|consignment|shipment|docket") ? "tracking no." : "ID";
            out.add(new Action(COPY, "Copy " + name + " " + id, id));
        }
        Matcher u = Patterns.WEB_URL.matcher(body);
        if (u.find()) {
            String url = u.group();
            if (!url.matches("(?i)^https?://.*")) url = "https://" + url;
            boolean map = MAP_LINK.matcher(url).find();
            if (url.contains(".") && !url.matches("(?i)https://[0-9.]+")) out.add(new Action(map ? MAP : LINK, map ? "📍 Open map" : "🔗 Open link", url));
        }
        Matcher a = ADDRESS.matcher(body);
        if (a.find()) out.add(new Action(MAP, "📍 Show on map", a.group(1).trim()));
        Matcher p = Patterns.PHONE.matcher(body);
        while (p.find()) {
            String num = p.group();
            String digits = num.replaceAll("[^0-9]", "");
            if (digits.length() < 8 || digits.length() > 13 || digits.equals(otpCode)) continue;
            out.add(new Action(CALL, "📞 Call " + num.trim(), num.trim()));
            break;
        }
        Matcher e = Patterns.EMAIL_ADDRESS.matcher(body);
        if (e.find()) out.add(new Action(EMAIL, "✉ Email", e.group()));
        return out;
    }
}
