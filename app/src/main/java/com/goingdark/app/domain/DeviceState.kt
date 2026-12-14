package com.goingdark.app.domain

/** Actual device state as read back through the Shizuku service. Null = unknown. */
data class ActualState(
    val wifi: Boolean?,
    val data: Boolean?,
    /** Radio power per subscription id. Empty when enumeration failed. */
    val radio: Map<Int, Boolean>,
    /** Subscription ids the service enumerated. Empty means the active SIM list could not be verified. */
    val subs: List<Int>,
    val readErrors: List<String> = emptyList(),
) {
    val missingSubs: List<Int> get() = subs.filterNot(radio::containsKey)
    val radioKnown: Boolean get() = subs.isNotEmpty() && missingSubs.isEmpty()
    val radioAllOn: Boolean? get() = if (radioKnown) radio.values.all { it } else null
    val radioAllOff: Boolean? get() = if (radioKnown) radio.values.none { it } else null
    val callsOn: Boolean? get() = when {
        radio.values.any { it } -> true
        radioAllOff == true -> false
        else -> null
    }

    /** Everything Going Dark turns off is verifiably off. */
    val fullyOffline: Boolean
        get() = wifi == false && data == false && radioAllOff == true

    /** A SIM disappearing mid-operation must not make its radio look off on Home. */
    fun withExpectedSims(expected: Set<Int>): ActualState {
        val missing = expected - subs.toSet()
        if (missing.isEmpty()) return this
        return copy(
            subs = subs + missing,
            readErrors = readErrors + "Could not verify SIM ${missing.joinToString()}",
        )
    }

    fun verifiedOfflineFor(expected: List<Int>) =
        fullyOffline && expected.isNotEmpty() && subs.containsAll(expected)
}

enum class StatusKind { ONLINE, OFFLINE, PARTIAL, UNKNOWN }

/**
 * Headline status is always derived from the *actual* device state, never
 * from what the app last intended. That is what makes manual changes in
 * system Settings show up immediately (on the next refresh).
 */
fun deriveStatus(actual: ActualState?): StatusKind = when {
    actual == null -> StatusKind.UNKNOWN
    actual.wifi == null || actual.data == null || !actual.radioKnown -> StatusKind.PARTIAL
    actual.fullyOffline -> StatusKind.OFFLINE
    actual.radioAllOn == true && (actual.wifi == true || actual.data == true) -> StatusKind.ONLINE
    else -> StatusKind.PARTIAL
}

fun statusHeadline(kind: StatusKind): String = when (kind) {
    StatusKind.ONLINE -> "Online"
    StatusKind.OFFLINE -> "Offline"
    StatusKind.PARTIAL -> "Partially offline"
    StatusKind.UNKNOWN -> "Status unknown"
}

/** Use the reported settings, without promising network coverage. */
fun partialExplanation(actual: ActualState): String = when {
    actual.subs.isEmpty() -> "Couldn’t verify which SIMs are active."
    actual.missingSubs.isNotEmpty() -> "Couldn’t read the radio for SIM ${actual.missingSubs.joinToString(", ")}."
    actual.wifi == null || actual.data == null -> "Some connection settings are unavailable."
    actual.radioAllOn == true -> "The cellular radio is still on."
    actual.callsOn == true -> "At least one cellular radio is still on."
    actual.wifi == true && actual.data == true -> "Wi-Fi and mobile data are still on."
    actual.wifi == true -> "Wi-Fi is still on."
    else -> "Mobile data is still on."
}

data class OfflineLockTargets(
    val disableWifi: Boolean,
    val disableData: Boolean,
) {
    val any: Boolean get() = disableWifi || disableData
}

/** Android WifiManager states 2 (ENABLING) and 3 (ENABLED) mean Wi-Fi is turning on or on. */
fun isWifiStateTurningOnOrOn(wifiEnabledState: Int): Boolean =
    wifiEnabledState == 2 || wifiEnabledState == 3

/**
 * Decides which connections must be forced back off while Going Dark holds
 * the phone in verified offline mode. Never fires during an active repository
 * transition (such as Go Online) or when offline mode is not active.
 */
fun evaluateOfflineLock(
    intendedOffline: Boolean,
    operationInFlight: Boolean,
    wifiOn: Boolean,
    dataOn: Boolean,
): OfflineLockTargets {
    if (!intendedOffline || operationInFlight) {
        return OfflineLockTargets(disableWifi = false, disableData = false)
    }
    return OfflineLockTargets(
        disableWifi = wifiOn,
        disableData = dataOn,
    )
}
