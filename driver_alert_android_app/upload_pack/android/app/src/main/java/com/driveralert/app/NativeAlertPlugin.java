package com.driveralert.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.telephony.SmsManager;

import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Native helpers that a web page is not allowed to do by itself:
 *   speak()            - Android text-to-speech (the WebView speechSynthesis is often silent)
 *   sendSms()          - sends an SMS without opening the messages app
 *   placeCall()        - starts a phone call without opening the dialer
 *   getLocation()      - GPS / network location
 *   ensurePermissions()- asks for SMS, phone call and location permission
 */
@CapacitorPlugin(
    name = "NativeAlert",
    permissions = {
        @Permission(alias = "sms", strings = { Manifest.permission.SEND_SMS }),
        @Permission(alias = "call", strings = { Manifest.permission.CALL_PHONE }),
        @Permission(alias = "location", strings = {
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        })
    }
)
public class NativeAlertPlugin extends Plugin {

    private TextToSpeech tts;
    private boolean ttsReady = false;

    @Override
    public void load() {
        try {
            tts = new TextToSpeech(getContext(), status -> {
                if (status != TextToSpeech.SUCCESS || tts == null) return;
                int r = tts.setLanguage(new Locale("en", "IN"));
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                    r = tts.setLanguage(Locale.US);
                }
                // alarm usage: speaks loudly even when the media volume is low
                tts.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
                ttsReady = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
            });
        } catch (Exception e) {
            ttsReady = false;
        }
    }

    @Override
    protected void handleOnDestroy() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
    }

    private boolean granted(String alias) {
        return getPermissionState(alias) == PermissionState.GRANTED;
    }

    private JSObject states() {
        JSObject o = new JSObject();
        o.put("sms", granted("sms"));
        o.put("call", granted("call"));
        o.put("location", granted("location"));
        return o;
    }

    // ------------------------------------------------------------------ permissions
    @PluginMethod
    public void ensurePermissions(PluginCall call) {
        List<String> missing = new ArrayList<>();
        if (!granted("sms")) missing.add("sms");
        if (!granted("call")) missing.add("call");
        if (!granted("location")) missing.add("location");
        if (missing.isEmpty()) {
            call.resolve(states());
            return;
        }
        requestPermissionForAliases(missing.toArray(new String[0]), call, "permissionsDone");
    }

    @PermissionCallback
    private void permissionsDone(PluginCall call) {
        call.resolve(states());
    }

    // ------------------------------------------------------------------ voice
    @PluginMethod
    public void speak(PluginCall call) {
        String text = call.getString("text", "");
        if (tts == null || !ttsReady) {
            call.reject("Text-to-speech is not ready on this phone");
            return;
        }
        Bundle params = new Bundle();
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, "driver-alert");
        call.resolve();
    }

    // ------------------------------------------------------------------ SMS
    @PluginMethod
    public void sendSms(PluginCall call) {
        String phone = call.getString("phone", "");
        String message = call.getString("message", "");
        if (phone.isEmpty() || message.isEmpty()) {
            call.reject("Phone number or message is empty");
            return;
        }
        if (!granted("sms")) {
            call.reject("SMS permission was not allowed");
            return;
        }
        try {
            SmsManager sm = Build.VERSION.SDK_INT >= 31
                ? getContext().getSystemService(SmsManager.class)
                : SmsManager.getDefault();
            ArrayList<String> parts = sm.divideMessage(message);
            if (parts.size() > 1) {
                sm.sendMultipartTextMessage(phone, null, parts, null, null);
            } else {
                sm.sendTextMessage(phone, null, message, null, null);
            }
            JSObject ret = new JSObject();
            ret.put("parts", parts.size());
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("SMS failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ phone call
    @PluginMethod
    public void placeCall(PluginCall call) {
        String phone = call.getString("phone", "");
        if (phone.isEmpty()) {
            call.reject("Phone number is empty");
            return;
        }
        if (!granted("call")) {
            call.reject("Phone call permission was not allowed");
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(phone)));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (Exception e) {
            call.reject("Call failed: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ location
    @SuppressLint("MissingPermission")
    @PluginMethod
    public void getLocation(PluginCall call) {
        if (!granted("location")) {
            call.reject("Location permission was not allowed");
            return;
        }
        final int timeoutMs = call.getInt("timeoutMs", 10000);
        final LocationManager lm = (LocationManager) getContext().getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) {
            call.reject("Location service is not available");
            return;
        }

        // 1. a very recent fix is good enough
        Location best = null;
        for (String p : new String[] { LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER }) {
            try {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (Exception ignored) { }
        }
        final Location lastKnown = best;
        if (lastKnown != null && System.currentTimeMillis() - lastKnown.getTime() < 30000) {
            call.resolve(toJs(lastKnown));
            return;
        }

        // 2. otherwise wait for a fresh fix, and fall back to the last known one on timeout
        final boolean gpsOn = lm.isProviderEnabled(LocationManager.GPS_PROVIDER);
        final boolean netOn = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
        if (!gpsOn && !netOn) {
            if (lastKnown != null) call.resolve(toJs(lastKnown));
            else call.reject("Location is switched off. Turn on Location in the phone settings.");
            return;
        }

        final Handler handler = new Handler(Looper.getMainLooper());
        final boolean[] done = { false };
        final LocationListener[] listeners = new LocationListener[2];

        LocationListener listener = new LocationListener() {
            @Override
            public void onLocationChanged(Location l) {
                if (done[0]) return;
                done[0] = true;
                cleanup(lm, listeners);
                call.resolve(toJs(l));
            }
            @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
            @Override public void onProviderEnabled(String provider) { }
            @Override public void onProviderDisabled(String provider) { }
        };
        listeners[0] = listener;

        try {
            if (gpsOn) lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 0, 0, listener, Looper.getMainLooper());
            if (netOn) lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 0, 0, listener, Looper.getMainLooper());
        } catch (Exception e) {
            if (lastKnown != null) call.resolve(toJs(lastKnown));
            else call.reject("Could not read location: " + e.getMessage());
            return;
        }

        handler.postDelayed(() -> {
            if (done[0]) return;
            done[0] = true;
            cleanup(lm, listeners);
            if (lastKnown != null) call.resolve(toJs(lastKnown));
            else call.reject("No location fix yet. Go outside or near a window and try again.");
        }, timeoutMs);
    }

    @SuppressLint("MissingPermission")
    private void cleanup(LocationManager lm, LocationListener[] listeners) {
        try {
            if (listeners[0] != null) lm.removeUpdates(listeners[0]);
        } catch (Exception ignored) { }
    }

    private JSObject toJs(Location l) {
        JSObject o = new JSObject();
        o.put("lat", l.getLatitude());
        o.put("lon", l.getLongitude());
        o.put("acc", l.hasAccuracy() ? l.getAccuracy() : 0);
        o.put("ageMs", Math.max(0, System.currentTimeMillis() - l.getTime()));
        return o;
    }
}
