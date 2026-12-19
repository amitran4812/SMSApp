package com.amit.otpforwarder;

import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.provider.Telephony;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Picture and group messages (MMS). Android leaves the MMS file format to the messaging app,
 * so this class reads and writes the binary MMS format (OMA MMS 1.2 encapsulation) directly.
 */
final class Mms {
    private Mms() {}

    // Header field codes (already OR-ed with 0x80).
    private static final int H_CONTENT_LOCATION = 0x83, H_CONTENT_TYPE = 0x84, H_DATE = 0x85,
            H_FROM = 0x89, H_MESSAGE_ID = 0x8B, H_MESSAGE_TYPE = 0x8C, H_SUBJECT = 0x96,
            H_TO = 0x97, H_CC = 0x82, H_TRANSACTION_ID = 0x98;
    private static final int TYPE_SEND_REQ = 0x80, TYPE_NOTIFICATION_IND = 0x82, TYPE_RETRIEVE_CONF = 0x84;

    static final class Part {
        String type;
        String charset = "UTF-8";
        byte[] data;
    }

    static final class Pdu {
        int messageType = -1;
        String contentLocation, transactionId, messageId, from, subject;
        List<String> to = new ArrayList<>();
        long date;
        List<Part> parts = new ArrayList<>();
    }

    // ------------------------------------------------------------------ parsing
    private static final class Reader {
        final byte[] b;
        int p;
        Reader(byte[] b, int p) { this.b = b; this.p = p; }
        boolean more() { return p < b.length; }
        int u8() { return b[p++] & 0xFF; }
        int peek() { return b[p] & 0xFF; }
        long uintvar() {
            long v = 0;
            for (int i = 0; i < 5 && more(); i++) {
                int x = u8();
                v = (v << 7) | (x & 0x7F);
                if ((x & 0x80) == 0) break;
            }
            return v;
        }
        String cstring() {
            int s = p;
            while (p < b.length && b[p] != 0) p++;
            String r = new String(b, s, p - s, StandardCharsets.ISO_8859_1);
            if (p < b.length) p++;
            if (!r.isEmpty() && r.charAt(0) == 0x7F) r = r.substring(1);
            return r;
        }
        /** Returns the raw bytes of one header value using the generic WSP value rules. */
        byte[] value() {
            int x = peek();
            int start, len;
            if (x <= 30) { p++; len = x; start = p; }
            else if (x == 31) { p++; len = (int) uintvar(); start = p; }
            else if (x < 128) { start = p; while (p < b.length && b[p] != 0) p++; len = p - start + (p < b.length ? 1 : 0); p = start; }
            else { start = p; len = 1; }
            len = Math.min(len, b.length - start);
            byte[] out = new byte[len];
            System.arraycopy(b, start, out, 0, len);
            p = start + len;
            return out;
        }
    }

    static Pdu parse(byte[] data) {
        Pdu pdu = new Pdu();
        if (data == null) return pdu;
        Reader r = new Reader(data, 0);
        try {
            while (r.more()) {
                int h = r.u8();
                if (h < 0x80) { r.p--; r.cstring(); r.cstring(); continue; } // application header
                if (h == H_CONTENT_TYPE) {
                    String ct = contentType(r);
                    if (ct.contains("multipart")) parseMultipart(r, pdu);
                    else {
                        Part part = new Part();
                        part.type = ct;
                        part.data = new byte[data.length - r.p];
                        System.arraycopy(data, r.p, part.data, 0, part.data.length);
                        pdu.parts.add(part);
                    }
                    break;
                }
                byte[] v = r.value();
                switch (h) {
                    case H_MESSAGE_TYPE: pdu.messageType = v[0] & 0xFF; break;
                    case H_CONTENT_LOCATION: pdu.contentLocation = text(v); break;
                    case H_TRANSACTION_ID: pdu.transactionId = text(v); break;
                    case H_MESSAGE_ID: pdu.messageId = text(v); break;
                    case H_FROM: pdu.from = fromValue(v); break;
                    case H_SUBJECT: pdu.subject = encodedString(v); break;
                    case H_TO: case H_CC: {
                        String a = cleanAddress(encodedString(v));
                        if (!a.isEmpty()) pdu.to.add(a);
                        break;
                    }
                    case H_DATE: {
                        long d = 0;
                        for (int i = 0; i < v.length && i < 8; i++) d = (d << 8) | (v[i] & 0xFF);
                        pdu.date = d * 1000L;
                        break;
                    }
                    default: break;
                }
            }
        } catch (Exception ignored) { }
        return pdu;
    }

    private static String text(byte[] v) {
        int n = v.length;
        while (n > 0 && v[n - 1] == 0) n--;
        int s = (n > 0 && (v[0] & 0xFF) == 0x7F) ? 1 : 0;
        return new String(v, s, Math.max(0, n - s), StandardCharsets.UTF_8);
    }

    /** Encoded-string-value: plain text, or (value-length already stripped) charset + text. */
    private static String encodedString(byte[] v) {
        if (v.length == 0) return "";
        int first = v[0] & 0xFF;
        if (first >= 32 && first < 128) return text(v);
        Reader r = new Reader(v, 0);
        int cs = 106;
        int x = r.peek();
        if (x >= 0x80) { cs = r.u8() & 0x7F; }
        else if (x <= 30) { int len = r.u8(); cs = 0; for (int i = 0; i < len; i++) cs = (cs << 8) | r.u8(); }
        byte[] rest = new byte[v.length - r.p];
        System.arraycopy(v, r.p, rest, 0, rest.length);
        int n = rest.length;
        while (n > 0 && rest[n - 1] == 0) n--;
        int s = (n > 0 && (rest[0] & 0xFF) == 0x7F) ? 1 : 0;
        return new String(rest, s, Math.max(0, n - s), charset(cs));
    }

    private static String fromValue(byte[] v) {
        if (v.length == 0 || (v[0] & 0xFF) == 0x81) return "";
        byte[] rest = new byte[v.length - 1];
        System.arraycopy(v, 1, rest, 0, rest.length);
        if (rest.length > 0 && (rest[0] & 0xFF) <= 31) {
            Reader r = new Reader(rest, 0);
            byte[] inner = r.value();
            return cleanAddress(encodedString(inner));
        }
        return cleanAddress(encodedString(rest));
    }

    static String cleanAddress(String a) {
        if (a == null) return "";
        int i = a.indexOf("/TYPE=");
        return (i >= 0 ? a.substring(0, i) : a).trim();
    }

    static Charset charset(int mib) {
        switch (mib) {
            case 3: return StandardCharsets.US_ASCII;
            case 4: return StandardCharsets.ISO_8859_1;
            case 1000: return StandardCharsets.UTF_16BE;
            case 1015: return StandardCharsets.UTF_16;
            default: return StandardCharsets.UTF_8;
        }
    }

    private static String wellKnownType(int v) {
        switch (v) {
            case 0x01: case 0x03: return "text/plain";
            case 0x02: return "text/html";
            case 0x1D: return "image/gif";
            case 0x1E: return "image/jpeg";
            case 0x20: return "image/png";
            case 0x21: return "image/vnd.wap.wbmp";
            case 0x22: case 0x23: return "application/vnd.wap.multipart.mixed";
            case 0x26: return "application/vnd.wap.multipart.alternative";
            case 0x33: return "application/vnd.wap.multipart.related";
            default: return "application/octet-stream";
        }
    }

    private static int lastCharset = 106;

    /** Reads a Content-Type value and leaves the reader after it. Sets lastCharset from parameters. */
    private static String contentType(Reader r) {
        lastCharset = 106;
        int x = r.peek();
        if (x >= 0x80) { r.u8(); return wellKnownType(x & 0x7F); }
        if (x >= 32) return r.cstring().toLowerCase(Locale.ROOT);
        long len = x <= 30 ? r.u8() : (r.u8() == 31 ? r.uintvar() : 0);
        int end = (int) Math.min(r.b.length, r.p + len);
        String type;
        int y = r.peek();
        if (y >= 0x80) { r.u8(); type = wellKnownType(y & 0x7F); }
        else type = r.cstring().toLowerCase(Locale.ROOT);
        while (r.p < end) {
            int param = r.u8();
            if (param == 0x81) { // charset
                int c = r.peek();
                if (c >= 0x80) lastCharset = r.u8() & 0x7F;
                else if (c <= 30) { int l = r.u8(); int cs = 0; for (int i = 0; i < l; i++) cs = (cs << 8) | r.u8(); lastCharset = cs; }
                else r.cstring();
            } else if (param >= 0x80) {
                r.value();
            } else { r.p--; r.cstring(); r.value(); }
        }
        r.p = end;
        return type;
    }

    private static void parseMultipart(Reader r, Pdu pdu) {
        long n = r.uintvar();
        for (int i = 0; i < n && r.more(); i++) {
            int headersLen = (int) r.uintvar();
            int dataLen = (int) r.uintvar();
            int headersEnd = r.p + headersLen;
            Part part = new Part();
            part.type = contentType(r);
            part.charset = charset(lastCharset).name();
            r.p = headersEnd;
            int len = Math.min(dataLen, r.b.length - r.p);
            part.data = new byte[Math.max(0, len)];
            System.arraycopy(r.b, r.p, part.data, 0, part.data.length);
            r.p += len;
            if (part.type.contains("multipart")) {
                parseMultipart(new Reader(part.data, 0), pdu);
            } else {
                pdu.parts.add(part);
            }
        }
    }

    // ------------------------------------------------------------------ composing
    private static void uintvar(ByteArrayOutputStream o, long v) {
        int[] tmp = new int[5];
        int n = 0;
        do { tmp[n++] = (int) (v & 0x7F); v >>= 7; } while (v > 0 && n < 5);
        for (int i = n - 1; i >= 0; i--) o.write(tmp[i] | (i > 0 ? 0x80 : 0));
    }

    private static void cstr(ByteArrayOutputStream o, String s) {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        if (b.length > 0 && (b[0] & 0xFF) >= 0x80) o.write(0x7F);
        o.write(b, 0, b.length);
        o.write(0);
    }

    static byte[] compose(List<String> to, String text, byte[] jpeg) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(H_MESSAGE_TYPE); o.write(TYPE_SEND_REQ);
        o.write(H_TRANSACTION_ID); cstr(o, "T" + Long.toHexString(System.currentTimeMillis()));
        o.write(0x8D); o.write(0x92);                 // MMS version 1.2
        o.write(H_FROM); o.write(1); o.write(0x81);   // "insert my number"
        for (String a : to) {
            String addr = a.replaceAll("[^0-9+]", "");
            if (addr.isEmpty()) addr = a;
            o.write(H_TO); cstr(o, addr + "/TYPE=PLMN");
        }
        o.write(H_CONTENT_TYPE); o.write(0xA3);       // application/vnd.wap.multipart.mixed

        List<byte[][]> parts = new ArrayList<>();
        if (text != null && !text.isEmpty()) {
            ByteArrayOutputStream h = new ByteArrayOutputStream();
            h.write(3); h.write(0x83); h.write(0x81); h.write(0xEA); // text/plain; charset=utf-8
            h.write(0x8E); cstr(h, "text.txt");                       // Content-Location
            parts.add(new byte[][]{h.toByteArray(), text.getBytes(StandardCharsets.UTF_8)});
        }
        if (jpeg != null) {
            ByteArrayOutputStream h = new ByteArrayOutputStream();
            h.write(0x9E);                                           // image/jpeg
            h.write(0x8E); cstr(h, "image.jpg");
            parts.add(new byte[][]{h.toByteArray(), jpeg});
        }
        uintvar(o, parts.size());
        for (byte[][] p : parts) {
            uintvar(o, p[0].length);
            uintvar(o, p[1].length);
            o.write(p[0], 0, p[0].length);
            o.write(p[1], 0, p[1].length);
        }
        return o.toByteArray();
    }

    /** Shrinks a picture to a JPEG small enough for carriers (about 290 KB). */
    static byte[] jpegFrom(Context c, Uri image) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = c.getContentResolver().openInputStream(image)) { BitmapFactory.decodeStream(in, null, o); }
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / sample > 1600) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            Bitmap bmp;
            try (InputStream in = c.getContentResolver().openInputStream(image)) { bmp = BitmapFactory.decodeStream(in, null, o2); }
            if (bmp == null) return null;
            int maxDim = 1280;
            for (int attempt = 0; attempt < 6; attempt++) {
                Bitmap scaled = bmp;
                int longest = Math.max(bmp.getWidth(), bmp.getHeight());
                if (longest > maxDim) {
                    float f = maxDim / (float) longest;
                    scaled = Bitmap.createScaledBitmap(bmp, Math.round(bmp.getWidth() * f), Math.round(bmp.getHeight() * f), true);
                }
                for (int q = 85; q >= 45; q -= 10) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    scaled.compress(Bitmap.CompressFormat.JPEG, q, out);
                    if (out.size() <= 290 * 1024) return out.toByteArray();
                }
                maxDim = (int) (maxDim * 0.75f);
            }
        } catch (Exception ignored) { }
        return null;
    }

    // ------------------------------------------------------------------ sending
    static void send(Context c, List<String> to, String text, Uri image, int requestedSub) {
        int subId = Sender.resolveSim(c, requestedSub, -1);
        new Thread(() -> {
            byte[] jpeg = image == null ? null : jpegFrom(c, image);
            if (image != null && jpeg == null) { Notifier.failed(c, "picture could not be read"); return; }
            long threadId = Sms.threadIdFor(c, to);
            Uri row = persist(c, threadId, Telephony.Mms.MESSAGE_BOX_OUTBOX, true, null, to, text, jpeg, null, subId,
                    System.currentTimeMillis());
            try {
                byte[] pdu = compose(to, text, jpeg);
                File f = MmsFileProvider.newFile(c, "send");
                try (FileOutputStream fo = new FileOutputStream(f)) { fo.write(pdu); }
                Uri content = MmsFileProvider.uriFor(c, f);
                grant(c, content);
                Intent i = new Intent(c, MmsResultReceiver.class).setAction(MmsResultReceiver.ACTION_SENT)
                        .putExtra("row", row == null ? null : row.toString())
                        .putExtra("file", f.getAbsolutePath());
                PendingIntent pi = PendingIntent.getBroadcast(c, (int) System.nanoTime(), i,
                        PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
                Sender.manager(c, subId).sendMultimediaMessage(c, content, null, null, pi);
            } catch (Exception e) {
                if (row != null) setBox(c, row, Telephony.Mms.MESSAGE_BOX_FAILED);
                Notifier.failed(c, Contacts.names(c, to));
            }
        }).start();
    }

    static void grant(Context c, Uri content) {
        int flags = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        for (String pkg : new String[]{"com.android.phone", "com.android.mms.service"}) {
            try { c.grantUriPermission(pkg, content, flags); } catch (Exception ignored) { }
        }
    }

    static void setBox(Context c, Uri row, int box) {
        ContentValues v = new ContentValues();
        v.put("msg_box", box);
        try { c.getContentResolver().update(row, v, null, null); } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------ receiving
    static void download(Context c, byte[] notification, int subId) {
        Pdu n = parse(notification);
        if (n.messageType != TYPE_NOTIFICATION_IND || n.contentLocation == null) return;
        try {
            File f = MmsFileProvider.newFile(c, "recv");
            Uri content = MmsFileProvider.uriFor(c, f);
            grant(c, content);
            Intent i = new Intent(c, MmsResultReceiver.class).setAction(MmsResultReceiver.ACTION_DOWNLOADED)
                    .putExtra("file", f.getAbsolutePath())
                    .putExtra("from", n.from)
                    .putExtra("sub", subId);
            PendingIntent pi = PendingIntent.getBroadcast(c, (int) System.nanoTime(), i,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
            Sender.manager(c, subId).downloadMultimediaMessage(c, n.contentLocation, content, null, pi);
        } catch (Exception e) {
            Notifier.failed(c, "picture message from " + Contacts.name(c, n.from) + " could not be downloaded");
        }
    }

    /** Called with the downloaded message file. Saves it and shows a notification. */
    static void onDownloaded(Context c, File f, String fallbackFrom, int subId) {
        byte[] data;
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            data = o.toByteArray();
        } catch (Exception e) {
            return;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
        Pdu pdu = parse(data);
        if (pdu.messageType != TYPE_RETRIEVE_CONF) return;
        String from = pdu.from == null || pdu.from.isEmpty() ? Sms.nz(fallbackFrom) : pdu.from;

        // Group chat = sender + everyone else it was sent to, minus me.
        Set<String> mine = myNumbers(c);
        List<String> others = new ArrayList<>();
        for (String t : pdu.to) {
            if (!mine.contains(Contacts.key(t)) && !Contacts.key(t).equals(Contacts.key(from))) others.add(t);
        }
        List<String> members = new ArrayList<>();
        members.add(from);
        if (pdu.to.size() > 1) members.addAll(others);
        long threadId = Sms.threadIdFor(c, members);

        StringBuilder text = new StringBuilder();
        byte[] image = null;
        String imageType = null;
        for (Part p : pdu.parts) {
            if (p.type.startsWith("text/plain")) {
                if (text.length() > 0) text.append('\n');
                text.append(new String(p.data, Charset.forName(p.charset)));
            } else if (p.type.startsWith("image/") && image == null) {
                image = p.data;
                imageType = p.type;
            }
        }
        if (text.length() == 0 && pdu.subject != null) text.append(pdu.subject);
        long date = pdu.date > 0 ? pdu.date : System.currentTimeMillis();
        Uri row = persist(c, threadId, Telephony.Mms.MESSAGE_BOX_INBOX, false, from, pdu.to, text.toString(),
                image, imageType, subId, date);
        if (row != null && !Store.get(c).has(Store.MUTED, threadId)) {
            Notifier.message(c, threadId, from, text.length() > 0 ? text.toString() : "Picture", members.size() > 1);
        }
    }

    static Set<String> myNumbers(Context c) {
        Set<String> s = new HashSet<>();
        try {
            for (android.telephony.SubscriptionInfo si : Sender.sims(c)) {
                String n = Build.VERSION.SDK_INT >= 33
                        ? c.getSystemService(android.telephony.SubscriptionManager.class).getPhoneNumber(si.getSubscriptionId())
                        : si.getNumber();
                if (n != null && !n.isEmpty()) s.add(Contacts.key(n));
            }
        } catch (Exception ignored) { }
        return s;
    }

    /** Writes an MMS row with its address and part rows into the shared database. */
    static Uri persist(Context c, long threadId, int box, boolean outgoing, String from, List<String> to,
                       String text, byte[] image, String imageType, int subId, long dateMs) {
        try {
            ContentValues v = new ContentValues();
            v.put("thread_id", threadId);
            v.put("date", dateMs / 1000L);
            v.put("date_sent", dateMs / 1000L);
            v.put("msg_box", box);
            v.put("read", outgoing ? 1 : 0);
            v.put("seen", outgoing ? 1 : 0);
            v.put("m_type", outgoing ? 128 : 132);
            v.put("v", 18);
            v.put("ct_t", "application/vnd.wap.multipart.related");
            v.put("m_cls", "personal");
            v.put("pri", 129);
            v.put("rr", 129);
            v.put("d_rpt", 129);
            v.put("exp", 604800);
            v.put("tr_id", "T" + Long.toHexString(dateMs));
            if (subId >= 0) v.put("sub_id", subId);
            Uri row;
            try {
                row = c.getContentResolver().insert(Uri.parse("content://mms"), v);
            } catch (Exception e) {
                v.remove("sub_id");
                row = c.getContentResolver().insert(Uri.parse("content://mms"), v);
            }
            if (row == null) return null;
            String id = row.getLastPathSegment();

            Uri addrUri = Uri.parse("content://mms/" + id + "/addr");
            addAddr(c, addrUri, outgoing ? "insert-address-token" : from, 137);
            for (String t : to) addAddr(c, addrUri, t, 151);

            Uri partUri = Uri.parse("content://mms/" + id + "/part");
            int seq = 0;
            if (text != null && !text.isEmpty()) {
                ContentValues p = new ContentValues();
                p.put("mid", id);
                p.put("seq", seq++);
                p.put("ct", "text/plain");
                p.put("chset", 106);
                p.put("cid", "<text>");
                p.put("cl", "text.txt");
                p.put("text", text);
                c.getContentResolver().insert(partUri, p);
            }
            if (image != null) {
                ContentValues p = new ContentValues();
                p.put("mid", id);
                p.put("seq", seq);
                p.put("ct", imageType == null ? "image/jpeg" : imageType);
                p.put("cid", "<image>");
                p.put("cl", "image.jpg");
                Uri img = c.getContentResolver().insert(partUri, p);
                if (img != null) {
                    try (OutputStream os = c.getContentResolver().openOutputStream(img)) {
                        if (os != null) os.write(image);
                    }
                }
            }
            return row;
        } catch (Exception e) {
            return null;
        }
    }



    private static void addAddr(Context c, Uri addrUri, String address, int type) {
        if (address == null || address.isEmpty()) return;
        ContentValues a = new ContentValues();
        a.put("address", address);
        a.put("type", type);
        a.put("charset", 106);
        try { c.getContentResolver().insert(addrUri, a); } catch (Exception ignored) { }
    }
}
