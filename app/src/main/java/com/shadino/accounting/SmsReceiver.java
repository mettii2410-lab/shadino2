package com.shadino.accounting;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.telephony.SmsMessage;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Listens for incoming SMS and queues the ones coming from the user's
 * allowed bank sender numbers (numeric like 75053675 or alphanumeric
 * like B.QMEHRIRAN) into SharedPreferences, then posts a notification
 * with quick "register as income/expense" actions.
 * The WebView app picks them up through the JS bridge (getSmsQueue)
 * and shows a confirm dialog before saving them as income/expense.
 */
public class SmsReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null
                || !"android.provider.Telephony.SMS_RECEIVED".equals(intent.getAction())) return;

        SharedPreferences sp =
                context.getSharedPreferences("shadino_sms", Context.MODE_PRIVATE);
        if (!sp.getBoolean("enabled", false)) return;

        JSONArray allowed = parseArr(sp.getString("senders", "[]"));
        if (allowed.length() == 0) return;

        Bundle bundle = intent.getExtras();
        if (bundle == null) return;
        Object[] pdus = (Object[]) bundle.get("pdus");
        if (pdus == null || pdus.length == 0) return;

        String sender = null;
        StringBuilder body = new StringBuilder();
        String format = bundle.getString("format");
        for (Object pdu : pdus) {
            try {
                SmsMessage msg = SmsMessage.createFromPdu((byte[]) pdu, format);
                if (sender == null) sender = msg.getOriginatingAddress();
                String part = msg.getMessageBody();
                if (part != null) body.append(part);
            } catch (Exception ignored) { }
        }
        if (sender == null || body.length() == 0) return;

        // sender match: numeric or alphanumeric, case-insensitive; a short
        // entry like 75053675 also matches +9875053675 via endsWith
        boolean ok = false;
        String s = sender.trim().toLowerCase();
        for (int i = 0; i < allowed.length(); i++) {
            String a = String.valueOf(allowed.opt(i)).trim().toLowerCase();
            if (!a.isEmpty() && (s.equals(a) || s.endsWith(a) || a.endsWith(s))) {
                ok = true;
                break;
            }
        }
        if (!ok) return;   // unknown sender: never stored, never read

        // optional account/card number filter set by the user in settings
        String ac = sp.getString("ac", "").trim();
        if (!ac.isEmpty() && !body.toString().contains(ac)) return;

        long ts = System.currentTimeMillis();
        try {
            JSONArray q = new JSONArray(sp.getString("queue", "[]"));
            JSONObject item = new JSONObject();
            item.put("from", sender);
            item.put("text", body.toString());
            item.put("ts", ts);
            q.put(item);
            while (q.length() > 50) {           // keep at most 50 pending items
                JSONArray nq = new JSONArray();
                for (int i = 1; i < q.length(); i++) nq.put(q.get(i));
                q = nq;
            }
            sp.edit().putString("queue", q.toString()).apply();
        } catch (Exception ignored) { }

        postNotification(context, body.toString(), ts);
    }

    /* ---------------- notification ---------------- */

    private void postNotification(Context c, String body, long ts) {
        try {
            NotificationManager nm =
                    (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            String ch = "sms_bank";
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(new NotificationChannel(ch,
                        "پیامک‌های بانکی", NotificationManager.IMPORTANCE_DEFAULT));
            }
            long amt = parseAmount(body);
            boolean inc = isIncome(body), exp = isExpense(body);
            String title = "پیامک بانکی جدید";
            if (amt > 0 && inc && !exp) title = "⬆️ واریز " + fmt(amt) + " ریال";
            else if (amt > 0 && exp) title = "⬇️ برداشت " + fmt(amt) + " ریال";
            String text = body.length() > 120 ? body.substring(0, 120) + "…" : body;

            Intent open = new Intent(c, MainActivity.class);
            open.putExtra("shadino_sms", true)
                    .putExtra("sms_ts", ts)
                    .putExtra("sms_type", -1)
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(c, (int) ts, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(c, ch) : new Notification.Builder(c);
            b.setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setStyle(new Notification.BigTextStyle().bigText(body))
                    .setContentIntent(pi)
                    .setAutoCancel(true);

            for (int t = 0; t <= 1; t++) {
                Intent ai = new Intent(c, MainActivity.class);
                ai.putExtra("shadino_sms", true)
                        .putExtra("sms_ts", ts)
                        .putExtra("sms_type", t)
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                PendingIntent api = PendingIntent.getActivity(c, (int) ts + 101 + t, ai,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                b.addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_input_add,
                        t == 0 ? "ثبت در دخل" : "ثبت در هزینه", api).build());
            }
            nm.notify((int) (ts % 100000L), b.build());
        } catch (Exception ignored) { }
    }

    private static String fmt(long n) {
        return String.format(Locale.US, "%,d", n);
    }

    /* ---------------- shared text parsing (also used by MainActivity) ---------------- */

    static String enDigits(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
            if (c >= '\u06F0' && c <= '\u06F9') b.append((char) ('0' + (c - '\u06F0')));
            else if (c >= '\u0660' && c <= '\u0669') b.append((char) ('0' + (c - '\u0660')));
            else b.append(c);
        }
        return b.toString();
    }

    /** Amount extracted from a bank SMS text, 0 when not recognizable. */
    static long parseAmount(String txt) {
        String s = enDigits(txt).replace('\u066C', ',');
        Matcher m = Pattern
                .compile("(?:مبلغ|amount)[^0-9]{0,15}([0-9]{1,3}(?:,[0-9]{3})+|[0-9]{4,15})")
                .matcher(s);
        if (m.find()) return clean(m.group(1));
        m = Pattern.compile("([0-9]{1,3}(?:,[0-9]{3})+)").matcher(s);
        if (m.find()) return clean(m.group(1));
        m = Pattern.compile("([0-9]{4,15})\\s*(?:ریال|تومان|rial)", Pattern.CASE_INSENSITIVE).matcher(s);
        if (m.find()) return clean(m.group(1));
        return 0;
    }

    private static long clean(String n) {
        try {
            return Long.parseLong(n.replace(",", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    static boolean isIncome(String txt) {
        String s = enDigits(txt);
        String l = s.toLowerCase();
        return s.contains("واریز") || l.contains("deposit") || l.contains("credit");
    }

    static boolean isExpense(String txt) {
        String s = enDigits(txt);
        String l = s.toLowerCase();
        return s.contains("برداشت") || s.contains("خرید") || s.contains("خرج")
                || s.contains("بابت") || l.contains("debit") || l.contains("withdraw");
    }

    private static JSONArray parseArr(String json) {
        try {
            return new JSONArray(json);
        } catch (Exception e) {
            return new JSONArray();
        }
    }
}
