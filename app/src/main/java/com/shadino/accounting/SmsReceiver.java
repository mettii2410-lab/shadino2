package com.shadino.accounting;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.telephony.SmsMessage;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Listens for incoming SMS and queues the ones coming from the user's
 * allowed bank sender numbers into SharedPreferences.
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

        String sendersJson = sp.getString("senders", "[]");
        if (sendersJson.isEmpty()) return;

        JSONArray allowed;
        try {
            allowed = new JSONArray(sendersJson);
        } catch (Exception e) {
            return;
        }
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

        boolean ok = false;
        for (int i = 0; i < allowed.length(); i++) {
            String a = String.valueOf(allowed.opt(i)).trim();
            if (a.isEmpty()) continue;
            if (sender.equals(a) || sender.endsWith(a) || a.endsWith(sender)) {
                ok = true;
                break;
            }
        }
        if (!ok) return;   // unknown sender: never stored, never read

        // optional account/card number filter set by the user in settings
        String ac = sp.getString("ac", "").trim();
        if (!ac.isEmpty() && !body.toString().contains(ac)) return;

        try {
            JSONArray q = new JSONArray(sp.getString("queue", "[]"));
            JSONObject item = new JSONObject();
            item.put("from", sender);
            item.put("text", body.toString());
            item.put("ts", System.currentTimeMillis());
            q.put(item);
            while (q.length() > 50) {           // keep at most 50 pending items
                JSONArray nq = new JSONArray();
                for (int i = 1; i < q.length(); i++) nq.put(q.get(i));
                q = nq;
            }
            sp.edit().putString("queue", q.toString()).apply();
        } catch (Exception ignored) { }
    }
}
