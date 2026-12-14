package com.goingdark.app.shizuku;

/**
 * Contract between the app process and the Shizuku UserService
 * (OfflineService), which runs as the shell user.
 *
 * All methods return plain strings so no extra Parcelable types are needed.
 * Line-based protocols (parsed in OfflineRepository):
 *  - exec: first line "exit=<code>", remaining lines are combined stdout/stderr.
 *  - getSettingsState: lines "wifi_on=<raw>" and "mobile_data=<raw>"
 *    where <raw> is "1", "0", "null" or "" straight from `settings get`.
 *  - getSubscriptionIds: first line is a comma-separated list of subscription
 *    ids (may be empty); following lines starting with '#' are diagnostics.
 *  - getRadioState: lines "sub=<id> on=<true|false|unknown> via=<signature>";
 *    lines starting with '#' are diagnostics.
 *  - setRadio: lines "sub=<id> ok=<true|false>" for the verified end state,
 *    plus '#' diagnostic lines (winning signature, per-attempt errors).
 */
interface IOfflineService {
    String exec(String command);
    String getSettingsState();
    String getSubscriptionIds();
    String getRadioState(String subIdsCsv);
    String setRadio(String subIdsCsv, boolean turnOn, String callingPackage);
    String setOfflineLock(boolean active);
    String drainLockLog();
    int getPid();
    void destroy();
}
