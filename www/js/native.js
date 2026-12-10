/**
 * native.js - bridge to the Android plugin (NativeAlertPlugin.java).
 * Inside the APK it gives real voice, automatic SMS, automatic call and GPS.
 * In a normal browser every function returns null and the web fallbacks are used.
 */
const cap = globalThis.Capacitor;

export const NATIVE = !!(cap && cap.isNativePlatform && cap.isNativePlatform());

function plugin() {
  if (!NATIVE) return null;
  return (cap.Plugins && cap.Plugins.NativeAlert) || (cap.registerPlugin ? cap.registerPlugin('NativeAlert') : null);
}

export const hasNative = () => !!plugin();

/** Asks for SMS, call and location permission. Resolves {sms, call, location} or null. */
export async function ensurePermissions() {
  const p = plugin();
  if (!p) return null;
  try { return await p.ensurePermissions(); } catch (e) { return null; }
}

export async function speak(text) {
  const p = plugin();
  if (!p) return false;
  try { await p.speak({ text }); return true; } catch (e) { return false; }
}

/** Throws with a readable message when the SMS could not be sent. */
export async function sendSms(phone, message) {
  const p = plugin();
  if (!p) throw new Error('not running inside the app');
  return p.sendSms({ phone, message });
}

export async function placeCall(phone) {
  const p = plugin();
  if (!p) throw new Error('not running inside the app');
  return p.placeCall({ phone });
}

/** Resolves {lat, lon, acc} or null. */
export async function getLocation(timeoutMs = 10000) {
  const p = plugin();
  if (!p) return null;
  try {
    const r = await p.getLocation({ timeoutMs });
    return { lat: r.lat, lon: r.lon, acc: r.acc };
  } catch (e) {
    return null;
  }
}
