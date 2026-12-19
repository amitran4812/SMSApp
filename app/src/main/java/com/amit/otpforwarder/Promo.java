package com.amit.otpforwarder;

import java.util.regex.Pattern;

/** Spots promotional / spam SMS (ads, offers) so they can live in their own tab. */
final class Promo {
    private Promo() {}

    // Indian business sender IDs end in -P for promotional, -S service, -T transactional, -G government.
    private static final Pattern PROMO_HEADER = Pattern.compile("(?i)^[a-z]{2}-[a-z0-9]{3,9}-p$");
    private static final Pattern WORDS = Pattern.compile(
            "(?i)(\\boffers?\\b|\\bsale\\b|discount|\\d+ ?% ?off|\\bflat \\d|cashback|coupon|\\bdeals?\\b|\\bfree\\b|\\bwin\\b|"
                    + "hurry|limited (time|period)|shop now|buy now|order now|book now|click|subscribe|recharge now|best price|"
                    + "exclusive|lowest|upgrade now|claim|congratulations|lucky|jackpot|use code|promo|voucher|"
                    + "pre-?approved|instant loan|apply now|t&c|tnc|unsubscribe|reply stop|missed call)");

    static boolean businessSender(String address) {
        return address != null && address.matches(".*[A-Za-z].*") && !address.trim().startsWith("+");
    }

    /** True for ads from business senders. Never for OTPs or bank credit/debit messages. */
    static boolean looksPromo(String address, String body) {
        if (!businessSender(address)) return false;
        if (PROMO_HEADER.matcher(address.trim()).matches()) return true;
        if (body == null) return false;
        if (Otp.extract(body) != null) return false;
        if (Txn.parse(address, body) != null) return false;
        java.util.regex.Matcher m = WORDS.matcher(body);
        int hits = 0;
        while (m.find()) hits++;
        boolean link = body.matches("(?is).*(https?://|www\\.|bit\\.ly|\\.in/|\\.com/).*");
        return hits >= 2 || (hits >= 1 && link);
    }

    /** Spam tab membership for a chat: marked by you, or a single business sender that looks promotional. */
    static boolean isSpamThread(Store st, Sms.Thread t) {
        if (st.has(Store.SPAM, t.id)) return true;
        if (st.has(Store.NOT_SPAM, t.id) || t.addresses.size() != 1) return false;
        return looksPromo(t.addresses.get(0), t.hasDraft ? "" : t.snippet);
    }
}
