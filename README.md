# DialerPlaces 1.0.0-alpha4

Experimental personal-use LSPosed module for the supplied AOSP Dialer 19.0 (versionCode 250000). This is a source project, not a tested APK. It reuses the existing open-source dialer nearby results UI and targets only com.android.dialer. Google Maps is the source of the new place results. No proprietary Google Phone artwork or code is included.

## Build
- Extract the ZIP into a new private GitHub repository, including the hidden .github folder; use the repository root (settings.gradle must be at the root).
- Run Actions > Build DialerPlaces > Run workflow; download the artifact and extract app-debug.apk.
- Or install Android SDK 34 and Gradle 8.7 / Java 17 and run `gradle :app:assembleDebug`.
- GitHub hosted CI builds use ephemeral debug signing keys. Future builds may need uninstall/reinstall (which removes local settings and the key) unless you configure persistent signing. Never upload the Places key or a signing keystore to the repository.

## Google Cloud setup
1. Create a dedicated Cloud project, enable billing and **Places API (New)**. Create an API key. Restrict its API to Places API (New). Set conservative API quota limits in Cloud Console where offered; a budget alert alone does not cap charges.
2. Install app-debug.apk. Open DialerPlaces; copy its displayed package name and SHA-1 signing certificate fingerprint for the Android application restriction of the key (format with colons if the console requires it). Direct REST API Android restrictions should be tested as described in Google's security guidance; if the restriction is not supported by the endpoint, prefer a secure proxy rather than loosening it if security matters. No key belongs in source or chat.
3. Enter the key locally, choose a cap (default 100 attempts/UTC month, maximum 300, daily hard maximum 30), and enable Google Places search. The key is encrypted with Android Keystore and requests execute in the module's separate process.
4. Enable the module in LSPosed, scope ONLY the Phone app (com.android.dialer), and restart the Phone app when not on a call. Confirm Forward lookup is enabled in Phone settings; ensure Phone has Location permission and device Location is on. No replacement dialer or system APK changes needed.
5. Start with privacy mode enabled: search `places: Costco`. Wait a few seconds. A maximum of three results may appear under Nearby places. Then test a second known local business. If you want ordinary search text to trigger places results, disable the prefix setting in DialerPlaces, save, and restart Phone.
6. For testing only, ensure displayed number is correct before tapping; tapping a normal nearby row initiates the existing dialer's normal call flow.

## Troubleshooting
- If no results, open Maps briefly to establish a recent location, return to Phone and try again. Location older than 15 minutes is not used.
- Read LSPosed module logs or `adb logcat -d | findstr /i "DialerPlaces"` on Windows. Expected: Hooks installed; Nearby results: 1–3, or a status such as HTTP 403 (key, billing, API access or restriction), HTTP 429 (quota), rate (previous search still active), quota (local cap), or no location. Logs contain no key, typed query, coordinates or phone numbers.
- If results show incorrectly or Phone crashes, disable the module in LSPosed and force stop/reopen Phone (not during an active call). Share redacted diagnostics. All hooks are guarded and fail closed. No emergency calling or in-call hooks are used.
- Alpha limitations: native rendering, permissions, quick contact cards, UI attribution visibility, and calls need device testing. One request at a time, 1.5 s minimum between requests; if a previous request is active, retry after a pause. Results without normal phone numbers or requiring third-party attribution links are skipped. No legacy OSM provider replacement in this version; disabling the module restores stock behavior.
- Android Keystore protection is not absolute on rooted devices. Reinstallation/key rotation can reset the local counters; Cloud quota controls remain important. The app does not guarantee zero charges.

## Privacy
By default, only queries explicitly prefixed with places: are eligible for external lookup; turning off this option may send personal contact names typed in Phone. The module sends qualifying query and current/recent device position to Google Maps Platform (HTTPS), and displays returned business details temporarily in the existing dialer. No place results or location are persisted by this module. Normal OS call history may retain a number when actually called. The exported service accepts calls only from its own UID or an exclusive com.android.dialer UID; the key is not returned. The module records only usage counts and settings. Disable and forget key in the app to delete the encrypted credential. Google Maps policy/privacy: https://policies.google.com/privacy ; https://developers.google.com/maps/documentation/places/web-service/policies .

## Implementation
The supplied APK contains AospDialerApplication$1 with isEnabled returning false and getContentUri returning null. This module reconnects the nearby loader, uses Places Text Search (New), and creates MatrixCursor rows in the exact 12-column DATA_PROJECTION observed in the APK. The existing NearbyPlacesCursor and NearbyPlaceViewHolder render those rows and the existing click logic handles calling. The older directory provider now also routes nearby search to the isolated Google Places service while the module is active, using its own legacy contact projection. The newer loader does not call that provider. Google Maps textual attribution appears at the beginning of the compact business address line.

## Alpha 2 diagnostics
Native search scheduling now accepts granted approximate or precise location and works around the disabled/inlined extender gate. The API test button runs a standalone, explicitly typed business+city search (no device location), counts against the same caps, and reports HTTP status and result counts. Logs now include bridge status, location permission booleans, scheduling, loader entry and HTTP response status, with no key, query or coordinates. The usage counter refreshes on resume. SDK setup action updated to v4.

## Alpha 3
Supports the older DialtactsActivity / RegularSearchFragment lookup path through LookupProvider.query. Alpha 2 logs showed successful bridge calls but no new search fragment callbacks. Alpha 3 returns results in the legacy projection and retains the newer cursor path. Corrected the SettingsActivity variable shadowing build failure. Look for Legacy nearby provider query, Legacy query gate, Legacy nearby results, or Legacy search status in logs.

## Alpha 4: Google Maps action
Long-press a nearby business result and select Open in Google Maps. Normal taps still call; regular contact behavior is unchanged. The same Text Search request now includes the Place ID; the map URL uses this ID for the exact location, with business name and address as fallback. No additional Places request is made on opening Maps. If Maps is not installed, the URL is opened with another available handler. Only current result cursors carry the Place ID and address. The new UI action needs on-device testing; the legacy search backend is otherwise unchanged.
