package com.goingdark.app.domain

import android.content.Context
import android.os.DeadObjectException
import android.os.RemoteException
import com.goingdark.app.data.SavedSnapshot
import com.goingdark.app.data.StateStore
import com.goingdark.app.shizuku.IOfflineService
import com.goingdark.app.shizuku.ShizukuManager
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class OpResult(
    val success: Boolean,
    val headline: String,
    val errors: List<String> = emptyList(),
    /** True when the cellular radio is (still) on after the operation. */
    val radioStillOn: Boolean = false,
)

/**
 * All device mutations. Every step is verified by reading the actual
 * device state back through the service; nothing is reported as done
 * because a command merely exited cleanly.
 *
 * Snapshot rules (see README):
 *  - Saved before the first offline transition, only when no snapshot
 *    is pending.
 *  - Never overwritten while a snapshot is pending (in particular never
 *    while already offline, and never after a partial failure such as
 *    Wi-Fi off + radio still on).
 *  - Cleared only after a fully verified restore.
 */
class OfflineRepository(
    appContext: Context,
    private val store: StateStore,
    private val shizuku: ShizukuManager,
) {
    private val packageName: String = appContext.packageName
    private val mutex = Mutex()
    private val activeUserOps = AtomicInteger(0)
    private val _operationRunning = MutableStateFlow(false)
    val operationRunning: StateFlow<Boolean> = _operationRunning

    private val operationInFlight: Boolean
        get() = activeUserOps.get() > 0

    private suspend fun log(message: String) = store.appendLog(message)

    private fun service(): IOfflineService? = shizuku.service.value

    /**
     * The UserService binds asynchronously (notably right after the
     * permission grant). A fast first tap used to fail with
     * "not connected" and only a retry worked; wait briefly instead.
     */
    private suspend fun awaitService(timeoutMs: Long = 3_000): IOfflineService? {
        var remainingMs = timeoutMs
        while (remainingMs > 0) {
            service()?.let { return it }
            delay(200)
            remainingMs -= 200
        }
        return service()
    }

    /**
     * Poll the actual device state until [matches] or the deadline.
     * Radio power changes are asynchronous on the modem side and can take
     * several seconds to become visible; reading once, immediately, is
     * what used to make the first tap report failure and require a
     * second tap to complete.
     */
    private suspend fun awaitState(
        timeoutMs: Long = 12_000,
        matches: (ActualState) -> Boolean,
    ): ActualState? {
        var last = readActual()
        if (last?.let(matches) == true) return last
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            delay(600)
            val current = readActual() ?: continue
            last = current
            if (matches(current)) return current
        }
        return last
    }

    // ------------------------------------------------------------------
    // Reading actual state
    // ------------------------------------------------------------------

    suspend fun readActual(): ActualState? = withContext(Dispatchers.IO) {
        val svc = service() ?: return@withContext null
        try {
            drainServiceLockLog(svc)
            val subs = parseSubsResponse(svc.restricted("getSubscriptionIds") { it.getSubscriptionIds() })
            val subsCsv = if (subs.isEmpty()) "" else subs.joinToString(",")
            val settings = svc.restricted("getSettingsState") { it.getSettingsState() }
            val wifi = parseSetting(settings, "wifi_on")
            val data = parseSetting(settings, "mobile_data")
            val radioText = svc.restricted("getRadioState") { it.getRadioState(subsCsv) }
            val radio = parseRadioState(radioText)
            val errors = mutableListOf<String>()
            if (wifi == null) errors.add("Could not read Wi-Fi state (settings get global wifi_on)")
            if (data == null) errors.add("Could not read mobile data state (settings get global mobile_data)")
            if (subs.isEmpty()) errors.add("Could not verify the active SIM list")
            for (sub in subs) {
                if (sub !in radio) errors.add("Could not read the radio for SIM $sub")
            }
            ActualState(wifi = wifi, data = data, radio = radio, subs = subs, readErrors = errors)
        } catch (e: ServiceDead) {
            shizuku.onServiceCallDied()
            log("readActual: service died (${e.cause?.message ?: "unknown"})")
            null
        }
    }

    /**
     * Used by UI polling and resume checks: when offline mode is active, forces
     * any re-enabled Wi-Fi or mobile data back off before returning the reading
     * so the offline screen stays locked dark without flickering.
     */
    suspend fun readAndEnforceActual(): ActualState? {
        val intended = store.state.first().intendedOffline
        if (intended && !operationInFlight && !mutex.isLocked) {
            enforceOfflineNow(reason = "status check")?.let { return it }
        }
        return readActual()
    }

    /**
     * Immediately turns Wi-Fi and/or mobile data back off if Going Dark is
     * currently in verified offline mode. Safe to call from system callbacks;
     * never blocks or fights an active Go Online / Go Offline transition.
     */
    suspend fun enforceOfflineNow(
        reason: String,
        forceWifiOff: Boolean = false,
        forceDataOff: Boolean = false,
    ): ActualState? = withContext(Dispatchers.IO) {
        if (operationInFlight) return@withContext null
        if (!store.state.first().intendedOffline) {
            syncOfflineLockDisarmed()
            return@withContext null
        }
        mutex.withLock {
            if (operationInFlight || !store.state.first().intendedOffline) {
                return@withLock null
            }
            val svc = service() ?: return@withLock null
            setServiceOfflineLock(svc, active = true)
            drainServiceLockLog(svc)

            val current = readActual()
            val targets = evaluateOfflineLock(
                intendedOffline = true,
                operationInFlight = operationInFlight,
                wifiOn = forceWifiOff || current?.wifi == true,
                dataOn = forceDataOff || current?.data == true,
            )
            if (!targets.any) return@withLock current

            val enforceErrors = mutableListOf<String>()
            if (targets.disableWifi) {
                execChecked(svc, "svc wifi disable", enforceErrors, "Wi-Fi lock")
                log("Offline lock ($reason): Wi-Fi was turned on; switched back off")
            }
            if (targets.disableData) {
                execChecked(svc, "svc data disable", enforceErrors, "Mobile data lock")
                log("Offline lock ($reason): mobile data was turned on; switched back off")
            }
            delay(250)
            readActual()
        }
    }

    suspend fun syncOfflineLockDisarmed() = withContext(Dispatchers.IO) {
        val svc = service() ?: return@withContext
        setServiceOfflineLock(svc, active = false)
        drainServiceLockLog(svc)
    }

    // ------------------------------------------------------------------
    // Go offline
    // ------------------------------------------------------------------

    suspend fun goOffline(durationMillis: Long = 0L, onStep: (String) -> Unit = {}): OpResult {
        activeUserOps.incrementAndGet()
        _operationRunning.value = true
        return try {
            mutex.withLock { goOfflineLocked(durationMillis, onStep) }
        } finally {
            _operationRunning.value = activeUserOps.decrementAndGet() > 0
        }
    }

    private suspend fun goOfflineLocked(durationMillis: Long, onStep: (String) -> Unit): OpResult {
        val svc = awaitService() ?: run {
            log("GoOffline aborted: OfflineService not connected")
            return OpResult(false, "Shizuku service is not connected. Nothing was changed.")
        }
        onStep("Reading current settings…")
        val persisted = store.state.first()
        val before = readActual()?.withExpectedSims(persisted.snapshot?.radio?.keys.orEmpty()) ?: run {
            val msg = "Could not read the current device state, so nothing was saved or changed."
            log("GoOffline aborted: $msg")
            return OpResult(false, msg)
        }
        val errors = mutableListOf<String>()

        // Save previous states BEFORE changing anything. Never overwrite a
        // pending snapshot: that covers "already offline" and also the
        // retry-after-partial-failure case (Wi-Fi already off by us).
        if (!before.radioKnown) {
            val msg = "Can’t verify every SIM. Check Shizuku and try again. No settings changed."
            log("GoOffline aborted: $msg ${before.readErrors}")
            return OpResult(false, msg, before.readErrors)
        }
        val subsForSnapshot = before.subs
        if (persisted.snapshot == null && !persisted.intendedOffline) {
            if (before.fullyOffline) {
                // Everything is already off (set in system Settings) and
                // there is no snapshot to protect. Snapshot the all-off
                // state so a later restore returns to exactly this.
                val snap = SavedSnapshot(
                    wifi = before.wifi == true,
                    data = before.data == true,
                    radio = before.radio.filterKeys { it >= 0 },
                )
                store.saveSnapshot(snap)
                log("GoOffline: saved previous state (${snap.describe()}) — device was already fully off")
            } else if (before.wifi != null && before.data != null) {
                val snap = SavedSnapshot(
                    wifi = before.wifi,
                    data = before.data,
                    radio = before.radio.filterKeys { it >= 0 },
                )
                store.saveSnapshot(snap)
                log("GoOffline: saved previous state (${snap.describe()})")
            } else {
                val msg = "Wi-Fi/mobile-data state could not be read, so no snapshot was saved and nothing was changed."
                log("GoOffline aborted: $msg")
                return OpResult(false, msg)
            }
        } else {
            log(
                "GoOffline: keeping existing saved state (${persisted.snapshot?.describe() ?: "none"}); " +
                    "intendedOffline=${persisted.intendedOffline} — snapshots are never overwritten while pending",
            )
        }

        onStep("Turning Wi-Fi off…")
        execChecked(svc, "svc wifi disable", errors, "Wi-Fi")
        onStep("Turning mobile data off…")
        execChecked(svc, "svc data disable", errors, "mobile data")

        onStep("Turning cellular radio off…")
        val radioResult = setRadioVerified(
            svc = svc,
            subs = subsForSnapshot,
            turnOn = false,
            stepLabel = "radio off",
            onStep = onStep,
        )
        errors.addAll(radioResult.errors)

        onStep("Verifying… (the radio can take a few seconds)")
        val after = awaitState { it.verifiedOfflineFor(subsForSnapshot) }
        val radioStillOn = after?.radioAllOn == true || (after?.radio?.values?.any { it } == true)

        val fullyOff = after?.verifiedOfflineFor(subsForSnapshot) == true
        return if (fullyOff) {
            val untilMillis = if (durationMillis > 0L) System.currentTimeMillis() + durationMillis else 0L
            store.setOfflineUntil(untilMillis)
            store.setIntendedOffline(true)
            setServiceOfflineLock(svc, active = true)
            val timerNote = if (untilMillis > 0L) " Auto-restore timer set for ${durationMillis / 60_000L} min." else ""
            log("GoOffline: verified OFFLINE (Wi-Fi off, data off, radio off). Offline lock armed; saved state kept for restore.$timerNote")
            OpResult(success = true, headline = "Offline. Wi-Fi, mobile data and the cellular radio are off.")
        } else {
            store.setOfflineUntil(0L)
            setServiceOfflineLock(svc, active = false)
            val detail = after?.let { actual ->
                "Verified state now: Wi-Fi ${word(actual.wifi)}, mobile data ${word(actual.data)}, " +
                    "radio ${radioWord(actual.radio)}."
            } ?: "State could not be re-read after the commands."
            log("GoOffline: PARTIAL FAILURE. $detail Errors: ${errors.joinToString(" | ").ifEmpty { "none recorded" }}")
            val headline = if (radioStillOn) {
                "Not offline — the cellular radio is still on, so callers can still reach you."
            } else {
                "Not fully offline. See the details below."
            }
            OpResult(success = false, headline = headline, errors = errors, radioStillOn = radioStillOn)
        }
    }

    // ------------------------------------------------------------------
    // Go online (exact restore)
    // ------------------------------------------------------------------

    suspend fun goOnline(onStep: (String) -> Unit = {}): OpResult {
        activeUserOps.incrementAndGet()
        _operationRunning.value = true
        return try {
            mutex.withLock { goOnlineLocked(onStep) }
        } finally {
            _operationRunning.value = activeUserOps.decrementAndGet() > 0
        }
    }

    private suspend fun goOnlineLocked(onStep: (String) -> Unit): OpResult {
        val svc = awaitService() ?: run {
            log("GoOnline aborted: OfflineService not connected")
            return OpResult(
                false,
                "Shizuku service is not connected. Restart Shizuku (see instructions), then tap Go Online again. Your saved settings are kept.",
            )
        }
        val snapshot = store.state.first().snapshot
        val errors = mutableListOf<String>()

        onStep("Reading current settings…")
        val before = readActual() ?: run {
            val msg = "Could not read the current device state, so nothing was restored yet. Your saved settings are kept."
            log("GoOnline aborted: $msg")
            return OpResult(false, msg)
        }

        // Disarm the offline lock before re-enabling Wi-Fi or mobile data.
        setServiceOfflineLock(svc, active = false)

        if (snapshot != null) {
            log("GoOnline: restoring saved state (${snapshot.describe()})")
        } else {
            log("GoOnline: no saved state found — turning Wi-Fi, mobile data and radio ON as a recovery fallback")
        }

        val wifiTarget = snapshot?.wifi ?: true
        val dataTarget = snapshot?.data ?: true

        onStep(if (wifiTarget) "Turning Wi-Fi on…" else "Restoring Wi-Fi off…")
        if (before.wifi == wifiTarget) {
            log("GoOnline: Wi-Fi already ${word(wifiTarget)} (as saved)")
        } else {
            execChecked(svc, if (wifiTarget) "svc wifi enable" else "svc wifi disable", errors, "Wi-Fi")
        }

        onStep(if (dataTarget) "Turning mobile data on…" else "Restoring mobile data off…")
        if (before.data == dataTarget) {
            log("GoOnline: mobile data already ${word(dataTarget)} (as saved)")
        } else {
            execChecked(svc, if (dataTarget) "svc data enable" else "svc data disable", errors, "mobile data")
        }

        // Radio: restore per-subscription exactly; subs that appeared after
        // the snapshot (different SIM) default to ON so they stay reachable.
        // Command targets: currently enumerated subs, or (enumeration
        // failed) the subs recorded in the snapshot. Subs that are in the
        // snapshot but no longer present are skipped and logged.
        val commandSubs = before.subs.ifEmpty {
            snapshot?.radio?.keys?.filter { it >= 0 }.orEmpty()
        }
        val removedSubs = snapshot?.radio?.keys.orEmpty().filter { it >= 0 && it !in before.subs }
        if (removedSubs.isNotEmpty() && before.subs.isNotEmpty()) {
            log("GoOnline: SIM(s) ${removedSubs.joinToString(", ")} from the saved state are no longer present; skipping them")
        }
        val subsOn = commandSubs.filter { (snapshot?.radio?.get(it) ?: true) }
        val subsOff = commandSubs.filterNot { (snapshot?.radio?.get(it) ?: true) }
        if (subsOn.isNotEmpty()) {
            onStep("Turning cellular radio on…")
            errors.addAll(
                setRadioVerified(svc, subsOn, turnOn = true, stepLabel = "radio on", onStep = onStep).errors,
            )
        }
        if (subsOff.isNotEmpty()) {
            onStep("Restoring radio off for saved-off SIMs…")
            errors.addAll(
                setRadioVerified(svc, subsOff, turnOn = false, stepLabel = "radio off (restore)", onStep = onStep).errors,
            )
        }
        if (commandSubs.isEmpty()) {
            // No subscription could be enumerated anywhere: use the
            // service's global (no-sub) radio path and verify globally.
            onStep("Turning cellular radio on…")
            errors.addAll(
                setRadioVerified(svc, emptyList(), turnOn = true, stepLabel = "radio on", onStep = onStep).errors,
            )
        }

        onStep("Verifying… (the radio can take a few seconds)")
        fun radioMatches(current: ActualState): Boolean {
            if (commandSubs.isNotEmpty() && !current.subs.containsAll(commandSubs)) return false
            val verifySubs = current.subs
            return if (verifySubs.isNotEmpty()) {
                verifySubs.all { sub -> current.radio[sub] == (snapshot?.radio?.get(sub) ?: true) }
            } else {
                current.radioAllOn == true
            }
        }
        val after = awaitState { current ->
            current.wifi == wifiTarget && current.data == dataTarget && radioMatches(current)
        }
        val matches = after != null &&
            after.wifi == wifiTarget &&
            after.data == dataTarget &&
            radioMatches(after)

        return if (matches) {
            store.clearSnapshot()
            log("GoOnline: verified restore complete. Saved state cleared.")
            OpResult(
                success = true,
                headline = if (snapshot != null) {
                    "Restored your saved settings."
                } else {
                    "Online — Wi-Fi, mobile data and radio are on."
                },
            )
        } else {
            // Leave offline lock disarmed while keeping the saved snapshot so
            // Home surfaces "Restore saved settings" without undoing restored Wi-Fi/data.
            store.setOfflineUntil(0L)
            store.setIntendedOffline(false)
            val detail = after?.let { actual ->
                "Verified state now: Wi-Fi ${word(actual.wifi)}, mobile data ${word(actual.data)}, " +
                    "radio ${radioWord(actual.radio)}."
            } ?: "State could not be re-read after the commands."
            log("GoOnline: PARTIAL FAILURE, saved state KEPT for retry. $detail Errors: ${errors.joinToString(" | ").ifEmpty { "none recorded" }}")
            OpResult(
                success = false,
                headline = "Restore did not fully succeed. Your saved settings are kept — tap Restore saved settings to retry.",
                errors = errors,
                radioStillOn = after?.radio?.values?.any { it } == true,
            )
        }
    }

    // ------------------------------------------------------------------
    // Debug raw radio test (does not touch snapshot/intended state)
    // ------------------------------------------------------------------

    suspend fun debugSetRadio(turnOn: Boolean, onStep: (String) -> Unit = {}): OpResult = mutex.withLock {
        val svc = awaitService() ?: run {
            log("Debug radio ${word(turnOn)} aborted: OfflineService not connected")
            return@withLock OpResult(false, "Shizuku service is not connected.")
        }
        val before = readActual()
        val subs = before?.subs.orEmpty()
        val result = setRadioVerified(
            svc = svc,
            subs = subs,
            turnOn = turnOn,
            stepLabel = if (turnOn) "radio on" else "radio off",
            onStep = onStep,
        )
        onStep("Verifying… (the radio can take a few seconds)")
        val after = awaitState { current ->
            val targets = subs.ifEmpty { current.radio.keys.toList() }
            targets.isNotEmpty() && targets.all { current.radio[it] == turnOn }
        }
        val targets = subs.ifEmpty { after?.radio?.keys.orEmpty() }
        val ok = after != null && targets.isNotEmpty() && targets.all { after.radio[it] == turnOn }
        log(
            "Debug radio ${word(turnOn)}: ${if (ok) "verified" else "NOT verified"}; " +
                "state=${after?.radio}; errors=${result.errors.joinToString(" | ").ifEmpty { "none" }}",
        )
        OpResult(
            success = ok,
            headline = if (ok) {
                if (turnOn) "Radio on (verified)." else "Radio off (verified)."
            } else {
                "Radio ${if (turnOn) "on" else "off"} could not be verified. See errors."
            },
            errors = result.errors,
            radioStillOn = after?.radio?.values?.any { it } == true,
        )
    }

    suspend fun discardSnapshot() {
        activeUserOps.incrementAndGet()
        try {
            mutex.withLock {
                val persisted = store.state.first()
                service()?.let { setServiceOfflineLock(it, active = false) }
                store.clearSnapshot()
                log("Debug: discarded saved state (${persisted.snapshot?.describe() ?: "none"}) and cleared offline intent by hand")
            }
        } finally {
            activeUserOps.decrementAndGet()
        }
    }

    // ------------------------------------------------------------------
    // Service helpers
    // ------------------------------------------------------------------

    private class ServiceDead(cause: Throwable?) : Exception(cause)

    /**
     * Signature-safe wrapper styles: the [IOfflineService] calls below go
     * through tiny extension helpers so a DeadObjectException anywhere is
     * converted once into [ServiceDead].
     */
    private inline fun <T> IOfflineService.restricted(what: String, block: (IOfflineService) -> T): T {
        try {
            return block(this)
        } catch (e: DeadObjectException) {
            throw ServiceDead(e)
        } catch (e: RemoteException) {
            throw ServiceDead(e)
        }
    }

    private fun setServiceOfflineLock(svc: IOfflineService, active: Boolean) {
        try {
            svc.restricted("setOfflineLock") { it.setOfflineLock(active) }
        } catch (e: ServiceDead) {
            shizuku.onServiceCallDied()
        }
    }

    private suspend fun drainServiceLockLog(svc: IOfflineService) {
        val lines = try {
            svc.restricted("drainLockLog") { it.drainLockLog() }
        } catch (_: ServiceDead) {
            return
        }
        if (lines.isBlank()) return
        for (line in lines.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isNotEmpty()) log(trimmed)
        }
    }

    private suspend fun execChecked(
        svc: IOfflineService,
        command: String,
        errors: MutableList<String>,
        label: String,
    ) {
        try {
            val response = withContext(Dispatchers.IO) { svc.restricted("exec") { it.exec(command) } }
            val exit = parseExit(response)
            val output = parseExecOutput(response).trim()
            if (exit != 0) {
                val msg = "$label: '$command' exited $exit${if (output.isNotEmpty()) " — $output" else ""}"
                errors.add(msg)
                log("exec '$command' -> exit=$exit output=${output.take(300)}")
            } else {
                log("exec '$command' -> exit=0${if (output.isNotEmpty()) " output=${output.take(200)}" else ""}")
            }
        } catch (e: ServiceDead) {
            shizuku.onServiceCallDied()
            errors.add("$label: Shizuku service died while running '$command'")
            log("exec '$command' failed: service died (${e.cause?.message ?: "unknown"})")
        }
    }

    private data class RadioAttempt(val errors: List<String>)

    private suspend fun setRadioVerified(
        svc: IOfflineService,
        subs: List<Int>,
        turnOn: Boolean,
        stepLabel: String,
        onStep: (String) -> Unit,
    ): RadioAttempt {
        val errors = mutableListOf<String>()
        val csv = subs.joinToString(",")
        val response = try {
            withContext(Dispatchers.IO) { svc.restricted("setRadio") { it.setRadio(csv, turnOn, packageName) } }
        } catch (e: ServiceDead) {
            shizuku.onServiceCallDied()
            val msg = "Cellular radio: Shizuku service died during $stepLabel"
            log(msg)
            return RadioAttempt(listOf(msg))
        }
        response.lineSequence().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("#")) {
                log("radio[$stepLabel] $trimmed")
                val sig = trimmed.removePrefix("# winningSignature=").trim()
                if (trimmed.startsWith("# winningSignature=") && sig.isNotEmpty()) {
                    store.setLastRadioSignature(sig)
                }
                if (trimmed.contains("error", ignoreCase = true) ||
                    trimmed.contains("failed", ignoreCase = true) ||
                    trimmed.contains("no setRadio", ignoreCase = true) ||
                    trimmed.contains("returned false", ignoreCase = true)
                ) {
                    errors.add("Radio $stepLabel: ${trimmed.removePrefix("#").trim()}")
                }
            }
        }
        val verified = parseRadioOk(response)
        val failedSubs = verified.filterValues { !it }.keys
        val unknownSubs = subs.filter { it !in verified }
        if (failedSubs.isNotEmpty()) {
            val subText = failedSubs.joinToString(", ") { if (it >= 0) "SIM $it" else "radio" }
            errors.add("Radio $stepLabel was not verified for $subText (still ${if (turnOn) "off" else "on"} after the command)")
        }
        if (unknownSubs.isNotEmpty() && subs.isNotEmpty()) {
            errors.add("Radio $stepLabel result could not be verified for ${unknownSubs.joinToString(", ")}")
        }
        if (errors.isEmpty()) {
            log("radio[$stepLabel] verified for subs=${subs.ifEmpty { listOf("default") }}")
        }
        return RadioAttempt(errors)
    }

    // ------------------------------------------------------------------
    // Parsing (protocols documented in IOfflineService.aidl)
    // ------------------------------------------------------------------

    private fun parseExit(response: String): Int =
        response.lineSequence().firstOrNull()?.trim()?.removePrefix("exit=")?.toIntOrNull() ?: -1

    private fun parseExecOutput(response: String): String =
        response.lineSequence().drop(1).joinToString("\n")

    private fun parseSetting(text: String, key: String): Boolean? {
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("$key=")) {
                return when (trimmed.removePrefix("$key=").trim()) {
                    "1" -> true
                    "0" -> false
                    else -> null
                }
            }
        }
        return null
    }

    private fun parseSubsResponse(text: String): List<Int> {
        val first = text.lineSequence().firstOrNull() ?: ""
        if (first.startsWith("#")) return emptyList()
        return first.split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it >= 0 }.distinct()
    }

    private fun parseRadioState(text: String): Map<Int, Boolean> {
        val result = mutableMapOf<Int, Boolean>()
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("sub=")) continue
            val sub = Regex("""sub=(-?\d+)""").find(trimmed)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            when (Regex("""on=(\S+)""").find(trimmed)?.groupValues?.get(1)) {
                "true" -> result[sub] = true
                "false" -> result[sub] = false
                else -> Unit // unknown: leave absent so callers see it as unread
            }
        }
        return result
    }

    private fun parseRadioOk(text: String): Map<Int, Boolean> {
        val result = mutableMapOf<Int, Boolean>()
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("sub=")) continue
            val sub = Regex("""sub=(-?\d+)""").find(trimmed)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            when (Regex("""ok=(\S+)""").find(trimmed)?.groupValues?.get(1)) {
                "true" -> result[sub] = true
                "false" -> result[sub] = false
                else -> Unit
            }
        }
        return result
    }

    private fun word(v: Boolean?): String = when (v) {
        true -> "on"
        false -> "off"
        null -> "unknown"
    }

    private fun radioWord(radio: Map<Int, Boolean>): String {
        if (radio.isEmpty()) return "unknown"
        return radio.entries.sortedBy { it.key }
            .joinToString(", ") { (sub, on) -> "${if (sub >= 0) "SIM $sub" else "radio"} ${word(on)}" }
    }
}
