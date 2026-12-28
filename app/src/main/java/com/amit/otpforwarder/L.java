package com.amit.otpforwarder;

import android.content.Context;

import java.util.HashMap;
import java.util.Map;

/** In-app language: English (default) or Hindi. Strings not in the table stay in English. */
final class L {
    private L() {}

    static final String[] CODES = {"", "en", "hi"};
    static final String[] NAMES = {"Phone's language", "English", "हिन्दी (Hindi)"};

    /** "" = follow the phone (Hindi if the phone is in Hindi), else "en" or "hi". */
    static String lang(Context c) { return Prefs.get(c).getString("lang", ""); }

    private static boolean hindi(Context c) {
        String l = lang(c);
        if (l.isEmpty()) l = java.util.Locale.getDefault().getLanguage();
        return "hi".equals(l);
    }

    static String t(Context c, String en) {
        if (!hindi(c)) return en;
        String h = HI.get(en);
        return h != null ? h : en;
    }

    private static final Map<String, String> HI = new HashMap<>();

    private static void hi(String en, String h) { HI.put(en, h); }

    static {
        // Home
        hi("Conversations", "बातचीत");
        hi("OTP", "ओटीपी");
        hi("Transactions", "लेन-देन");
        hi("Spam", "स्पैम");
        hi("Archived", "संग्रहित");
        hi("+  Start chat", "+  नई चैट");
        hi("Set as default SMS app", "डिफ़ॉल्ट SMS ऐप बनाएं");
        hi("Search", "खोजें");
        hi("Back", "वापस");
        hi("Highest refresh rate (120Hz) for smoother scrolling", "सबसे तेज़ रिफ्रेश रेट (120Hz), स्मूथ स्क्रॉलिंग");
        hi("More options", "और विकल्प");
        hi("conversations", "बातचीत");
        hi("No unread messages", "कोई अनपढ़ा मैसेज नहीं");
        hi("1 unread conversation", "1 अनपढ़ी बातचीत");
        hi("unread conversations", "अनपढ़ी बातचीत");
        hi("Sent messages", "भेजे गए संदेश");
        hi("Starred messages", "स्टार वाले संदेश");
        hi("Deleted messages", "हटाए गए संदेश");
        hi("Mark all as read", "सभी को पढ़ा हुआ करें");
        hi("Blocked numbers", "ब्लॉक किए गए नंबर");
        hi("Auto-forward OTPs", "ओटीपी ऑटो-फ़ॉरवर्ड");
        hi("Settings", "सेटिंग्स");
        hi("Export transactions (CSV)", "लेन-देन एक्सपोर्ट करें (CSV)");
        hi("No conversations yet", "अभी कोई बातचीत नहीं");
        hi("No archived conversations", "कोई संग्रहित बातचीत नहीं");
        hi("No promotional messages", "कोई प्रचार संदेश नहीं");
        hi("No bank credit or debit messages found yet.", "अभी कोई बैंक क्रेडिट या डेबिट संदेश नहीं मिला।");
        hi("No OTPs in the last 24 hours.\n\nOTP messages land here and are deleted automatically 24 hours after they arrive.",
                "पिछले 24 घंटों में कोई ओटीपी नहीं।\n\nओटीपी संदेश यहाँ आते हैं और 24 घंटे बाद अपने-आप हट जाते हैं।");
        // Chat actions
        hi("Pin to top", "ऊपर पिन करें");
        hi("Unpin", "पिन हटाएं");
        hi("Archive", "संग्रहित करें");
        hi("Unarchive", "संग्रह से निकालें");
        hi("Mark as read", "पढ़ा हुआ करें");
        hi("Mark as unread", "अनपढ़ा करें");
        hi("Mute notifications", "सूचनाएं बंद करें");
        hi("Unmute notifications", "सूचनाएं चालू करें");
        hi("Delete", "हटाएं");
        hi("Cancel", "रद्द करें");
        hi("Close", "बंद करें");
        hi("Copy", "कॉपी");
        hi("Mark as spam", "स्पैम चिह्नित करें");
        hi("Not spam", "स्पैम नहीं है");
        hi("Delete this conversation?", "यह बातचीत हटाएं?");
        // Conversation
        hi("Text message", "संदेश लिखें");
        hi("Add a caption", "कैप्शन जोड़ें");
        hi("Call", "कॉल करें");
        hi("View contact", "संपर्क देखें");
        hi("Add contact", "संपर्क जोड़ें");
        hi("Block number", "नंबर ब्लॉक करें");
        hi("Details", "विवरण");
        hi("Delete conversation", "बातचीत हटाएं");
        hi("Copy text", "टेक्स्ट कॉपी करें");
        hi("Forward", "फ़ॉरवर्ड करें");
        hi("Share", "शेयर करें");
        hi("Star", "स्टार करें");
        hi("Unstar", "स्टार हटाएं");
        hi("View details", "विवरण देखें");
        hi("Quick replies", "त्वरित जवाब");
        hi("Edit quick replies", "त्वरित जवाब बदलें");
        hi("Send from which SIM?", "किस सिम से भेजें?");
        hi("Today", "आज");
        hi("Yesterday", "कल");
        hi("✓ Sent", "✓ भेजा गया");
        hi("✓✓ Delivered", "✓✓ पहुँच गया");
        hi("🕓 Sending…", "🕓 भेजा जा रहा है…");
        hi("⚠ Not sent. Tap to retry", "⚠ नहीं भेजा गया। दोबारा भेजने के लिए टैप करें");
        // Transactions
        hi("Credited", "जमा");
        hi("Debited", "निकासी");
        hi("All", "सभी");
        hi("Money received", "पैसे मिले");
        hi("Money spent", "पैसे खर्च");
        hi("Top spends", "सबसे ज़्यादा खर्च");
        hi("Search amount, name or bank", "राशि, नाम या बैंक खोजें");
        hi("Open conversation", "बातचीत खोलें");
        hi("+  Add transaction", "+  लेन-देन जोड़ें");
        hi("Add transaction", "लेन-देन जोड़ें");
        hi("Edit transaction", "लेन-देन बदलें");
        hi("Transaction deleted", "लेन-देन हटाया गया");
        hi("Spent", "खर्च");
        hi("Received", "मिले");
        hi("Amount", "राशि");
        hi("Enter an amount", "राशि लिखें");
        hi("Paid to / received from", "किसे दिए / किससे मिले");
        hi("Date and time", "तारीख और समय");
        hi("Paid by", "भुगतान का तरीका");
        hi("Cash", "नकद");
        hi("Card", "कार्ड");
        hi("Bank transfer", "बैंक ट्रांसफ़र");
        hi("Other", "अन्य");
        hi("Category", "श्रेणी");
        hi("Note (optional)", "नोट (वैकल्पिक)");
        hi("Save", "सेव करें");
        hi("Edit", "बदलें");
        hi("Added by you", "आपने जोड़ा");
        hi("added by you", "आपने जोड़ा");
        hi("Already in your list?", "पहले से सूची में है?");
        hi("Add anyway", "फिर भी जोड़ें");
        hi("No transactions here", "यहाँ कोई लेन-देन नहीं");
        hi("Paid in cash or offline? Tap Add transaction.", "नकद या ऑफ़लाइन भुगतान किया? लेन-देन जोड़ें पर टैप करें।");
        // Settings
        hi("Language", "भाषा");
        hi("Text size", "टेक्स्ट का आकार");
        hi("SIM cards", "सिम कार्ड");
        hi("Messages", "संदेश");
        hi("OTP section", "ओटीपी सेक्शन");
        hi("Spam filter", "स्पैम फ़िल्टर");
        hi("Updates", "अपडेट");
        hi("Check for updates", "अपडेट देखें");
        hi("Default SMS app", "डिफ़ॉल्ट SMS ऐप");
        hi("Reliability", "विश्वसनीयता");
        hi("Notification settings", "सूचना सेटिंग्स");
        hi("Language & text size", "भाषा और टेक्स्ट आकार");
    }
}
