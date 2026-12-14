package com.goingdark.app.shizuku

import android.os.IBinder
import android.os.Process
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.system.exitProcess

/**
 * Shizuku UserService. Runs in a separate app_process as the shell user
 * (uid 2000 when Shizuku was started over ADB), started by Shizuku by class
 * name. It is NOT declared in AndroidManifest.xml (Shizuku docs pattern).
 *
 * Everything here uses reflection against hidden system APIs, because:
 *  - ITelephony / ISubscriptionManager are @hide and not in the public SDK.
 *  - Signatures differ across Android versions and OEMs (Samsung One UI in
 *    particular). We enumerate the methods that actually exist on the
 *    device at runtime and verify every change by reading state back.
 *
 * No Android app Context is available in this process, so all state is read
 * via shell commands (`settings get`, `svc ...`) or system binders.
 */
class OfflineService : IOfflineService.Stub() {

    // "com.goingdark.app" derived from our own class name, used as the
    // callingPackage argument many telephony methods now expect.
    private val appPackageName: String
        get() = javaClass.name.substringBefore(".shizuku.")

    override fun exec(command: String): String {
        val result = runShell(command)
        return buildString {
            append("exit=${result.exit}\n")
            append(result.output)
        }
    }

    override fun getSettingsState(): String {
        val wifi = firstToken(runShell("settings get global wifi_on").output)
        val data = firstToken(runShell("settings get global mobile_data").output)
        return "wifi_on=$wifi\nmobile_data=$data"
    }

    override fun getSubscriptionIds(): String {
        val diags = mutableListOf<String>()
        val (proxy, iface) = telephonyBinder("isub", "com.android.internal.telephony.ISub")
            ?: telephonyBinder("isub", I_SUBSCRIPTION_MANAGER) ?: run {
            return "\n# could not obtain ISubscriptionManager binder"
        }

        // 1) Bulk list, when present (name/signature varies by version/OEM).
        var found = emptyList<Int>()
        for (method in iface.methods.filter { it.name == "getActiveSubscriptionIdList" }) {
            val result = invokeQuiet(proxy, method, buildArgs(method.parameterTypes, turnOn = false, intValue = -1, pkg = appPackageName))
            val ids = (result as? IntArray)?.toList().orEmpty()
            if (ids.isNotEmpty()) {
                found = ids
                diags.add("# via=${signature(method)} -> ${ids.joinToString(",")}")
                break
            }
            diags.add("# ${signature(method)} returned ${result?.javaClass?.simpleName ?: "null"}")
        }

        // 2) Per-slot probing via getSubId(slotIndex).
        if (found.isEmpty()) {
            val getSubId = iface.methods.firstOrNull {
                it.name == "getSubId" && it.parameterTypes.any { p -> p == Int::class.javaPrimitiveType }
            }
            if (getSubId != null) {
                val probed = mutableListOf<Int>()
                for (slot in 0..3) {
                    val result = invokeQuiet(proxy, getSubId, buildArgs(getSubId.parameterTypes, turnOn = false, intValue = slot, pkg = appPackageName))
                    val sub = result as? Int
                    if (sub != null && sub >= 0 && sub !in probed) probed.add(sub)
                }
                if (probed.isNotEmpty()) {
                    found = probed
                    diags.add("# via=${signature(getSubId)} slots 0..3 -> ${probed.joinToString(",")}")
                }
            } else {
                diags.add("# no getSubId(slot) method on ISubscriptionManager")
            }
        }

        // A default subscription alone cannot establish how many SIMs are active.
        if (found.isEmpty()) {
            diags.add("# subscription enumeration failed; methods present: ${radioishNames(iface).take(20).joinToString(",")}")
        }
        return (found.joinToString(",") + "\n" + diags.joinToString("\n")).trimEnd()
    }

    override fun getRadioState(subIdsCsv: String): String {
        val diags = mutableListOf<String>()
        val (proxy, iface) = telephonyBinder("phone", I_TELEPHONY) ?: run {
            return parseSubs(subIdsCsv).joinToString("\n") { "sub=$it on=unknown via=none" } +
                "\n# could not obtain ITelephony binder"
        }
        val lines = mutableListOf<String>()
        for (sub in parseSubs(subIdsCsv)) {
            val (state, via, error) = readRadioOne(proxy, iface, sub, appPackageName)
            lines.add("sub=$sub on=${state ?: "unknown"} via=$via")
            if (error != null) diags.add("# $error")
        }
        return (lines + diags).joinToString("\n")
    }

    override fun setRadio(subIdsCsv: String, turnOn: Boolean, callingPackage: String): String {
        val pkg = callingPackage.ifBlank { appPackageName }
        val subs = parseSubs(subIdsCsv)
        val attempts = mutableListOf<String>()

        val (proxy, iface) = telephonyBinder("phone", I_TELEPHONY) ?: run {
            val resultLines = subs.joinToString("\n") { "sub=$it ok=false" }
            return resultLines + "\n# could not obtain ITelephony binder (ServiceManager.getService(\"phone\"))"
        }

        // Runtime signature detection: every setRadio* method that exists on
        // THIS device, per-subscription variants first.
        val candidates = iface.methods
            .filter { it.name.startsWith("setRadio") }
            .distinctBy { signature(it) }
            .sortedWith(
                compareBy<Method>(
                    { if (it.name.contains("ForSubscriber")) 0 else 1 },
                    { it.parameterTypes.size },
                    { it.name },
                ),
            )

        if (candidates.isEmpty()) {
            val resultLines = subs.joinToString("\n") { "sub=$it ok=false" }
            return resultLines +
                "\n# No setRadio* method exists on ITelephony on this device." +
                "\n# Radio-related methods present: ${radioishNames(iface).joinToString(", ")}"
        }

        var winningSignature: String? = null
        for (candidate in candidates) {
            val sig = signature(candidate)
            val perSub = candidate.parameterTypes.any { it == Int::class.javaPrimitiveType || it == Integer::class.java }
            val targets = if (perSub) subs.filter { it >= 0 } else listOf(-1)
            if (perSub && targets.isEmpty()) {
                attempts.add("# skip $sig: needs a subscription id but none could be enumerated")
                continue
            }
            for (sub in targets) {
                val args = buildArgs(candidate.parameterTypes, turnOn, sub, pkg)
                try {
                    val returned = candidate.invoke(proxy, *args)
                    if (returned == false) {
                        attempts.add("# $sig returned false for sub=$sub")
                    }
                } catch (e: InvocationTargetException) {
                    attempts.add("# error sub=$sub sig=$sig: ${describe(e.targetException ?: e)}")
                } catch (e: Exception) {
                    attempts.add("# error sub=$sub sig=$sig: ${describe(e)}")
                }
            }
            // Verify by reading the radio back. Only a verified change wins.
            // Radio power changes are asynchronous: poll briefly so a
            // candidate that worked is not mistaken for a failure (which
            // used to force a second user tap to finish the job).
            val states = waitForRadioState(proxy, iface, subs, pkg, turnOn)
            if (states.isNotEmpty() && states.values.all { it == turnOn }) {
                winningSignature = sig
                break
            }
            attempts.add("# $sig invoked but verified state is $states (wanted on=$turnOn)")
        }

        val finalStates = waitForRadioState(proxy, iface, subs, pkg, turnOn)
        val lines = mutableListOf<String>()
        for (sub in subs) {
            lines.add("sub=$sub ok=${finalStates[sub] == turnOn}")
        }
        if (winningSignature != null) {
            lines.add("# winningSignature=$winningSignature")
        } else {
            lines.add("# no setRadio signature verifiably changed the radio")
        }
        lines.addAll(attempts)
        return lines.joinToString("\n")
    }

    override fun getPid(): Int = Process.myPid()

    override fun destroy() {
        exitProcess(0)
    }

    // ------------------------------------------------------------------
    // Radio reads
    // ------------------------------------------------------------------

    /**
     * Read radio states, re-reading for up to ~2s while they have not yet
     * reached [turnOn]. Returns the last seen states either way.
     */
    private fun waitForRadioState(
        proxy: Any,
        iface: Class<*>,
        subs: List<Int>,
        pkg: String,
        turnOn: Boolean,
    ): Map<Int, Boolean?> {
        var states = subs.associateWith { readRadioOne(proxy, iface, it, pkg).first }
        var attempts = 0
        while (attempts < 4 && states.values.any { it != turnOn }) {
            try {
                Thread.sleep(500)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
            states = subs.associateWith { readRadioOne(proxy, iface, it, pkg).first }
            attempts++
        }
        return states
    }

    /** Returns (state, viaSignature, errorDescription). All null/false-safe. */
    private fun readRadioOne(proxy: Any, iface: Class<*>, sub: Int, pkg: String): Triple<Boolean?, String, String?> {
        val perSub = iface.methods.filter {
            (it.name == "isRadioOnForSubscriber" || it.name == "isRadioOnForSubscriberWithFeature") &&
                it.returnType == Boolean::class.javaPrimitiveType
        }
        val global = iface.methods.filter {
            (it.name == "isRadioOn" || it.name == "isRadioOnWithFeature") &&
                it.returnType == Boolean::class.javaPrimitiveType
        }
        val ordered = when {
            // A global answer cannot verify an individual SIM.
            sub >= 0 -> perSub.sortedBy { it.parameterTypes.size }
            else -> global.sortedBy { it.parameterTypes.size }
        }
        val errors = mutableListOf<String>()
        for (method in ordered) {
            try {
                val result = method.invoke(proxy, *buildArgs(method.parameterTypes, turnOn = false, intValue = sub, pkg = pkg))
                val on = result as? Boolean
                if (on != null) return Triple(on, signature(method), null)
                errors.add("${signature(method)} returned non-boolean: $result")
            } catch (e: InvocationTargetException) {
                errors.add("${signature(method)}: ${describe(e.targetException ?: e)}")
            } catch (e: Exception) {
                errors.add("${signature(method)}: ${describe(e)}")
            }
        }
        val tried = if (ordered.isEmpty()) "no isRadioOn* method exists" else errors.joinToString("; ")
        return Triple(null, "none", "readRadio sub=$sub failed: $tried")
    }

    // ------------------------------------------------------------------
    // Binder + reflection helpers
    // ------------------------------------------------------------------

    private fun telephonyBinder(serviceName: String, ifaceClassName: String): Pair<Any, Class<*>>? {
        return try {
            val serviceManager = Class.forName("android.os.ServiceManager")
            val getService = serviceManager.getMethod("getService", String::class.java)
            val binder = getService.invoke(null, serviceName) as? IBinder ?: return null
            val stubClass = Class.forName(ifaceClassName + '$' + "Stub")
            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            val proxy = asInterface.invoke(null, binder) ?: return null
            val iface = Class.forName(ifaceClassName)
            proxy to iface
        } catch (e: Exception) {
            null
        }
    }

    private fun invokeQuiet(target: Any, method: Method, args: Array<Any?>): Any? {
        return try {
            method.invoke(target, *args)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Builds arguments purely from the declared parameter types, so every
     * historical/OEM signature works: booleans get the desired power state,
     * ints get the subscription/slot, the first String gets the calling
     * package and any further Strings (feature ids on newer Android) get null.
     */
    private fun buildArgs(
        types: Array<Class<*>>,
        turnOn: Boolean,
        intValue: Int,
        pkg: String,
    ): Array<Any?> {
        var stringIndex = 0
        return Array(types.size) { i ->
            val t = types[i]
            when {
                t == Boolean::class.javaPrimitiveType || t == java.lang.Boolean::class.java -> turnOn
                t == Int::class.javaPrimitiveType || t == java.lang.Integer::class.java -> intValue
                t == Long::class.javaPrimitiveType || t == java.lang.Long::class.java -> intValue.toLong()
                t == String::class.java -> if (stringIndex++ == 0) pkg else null
                else -> null
            }
        }
    }

    private fun signature(method: Method): String =
        method.parameterTypes.joinToString(prefix = "${method.name}(", postfix = ")") { it.simpleName }

    private fun describe(e: Throwable): String =
        "${e.javaClass.name}: ${e.message?.take(300).orEmpty()}".trim()

    private fun radioishNames(iface: Class<*>): List<String> =
        iface.methods.map { it.name }.filter { it.contains("adio") }.distinct().sorted()

    private fun parseSubs(csv: String): List<Int> {
        val parsed = csv.split(",").mapNotNull { it.trim().toIntOrNull() }.filter { it >= 0 }.distinct()
        return if (parsed.isEmpty()) listOf(-1) else parsed
    }

    // ------------------------------------------------------------------
    // Shell
    // ------------------------------------------------------------------

    private data class ShellResult(val exit: Int, val output: String)

    private fun firstToken(text: String): String =
        text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: ""

    private fun runShell(command: String, timeoutMs: Long = 20_000): ShellResult {
        val process = try {
            ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        } catch (e: Exception) {
            return ShellResult(-1, "failed to start shell for '$command': ${describe(e)}")
        }
        val future = CompletableFuture.supplyAsync {
            process.inputStream.use { it.readBytes() }
        }
        val bytes = try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            process.destroyForcibly()
            return ShellResult(-1, "timed out after ${timeoutMs}ms running: $command")
        } catch (e: Exception) {
            process.destroyForcibly()
            return ShellResult(-1, "error running '$command': ${describe(e)}")
        }
        val exited = process.waitFor(2, TimeUnit.SECONDS)
        if (!exited) process.destroyForcibly()
        val exit = if (exited) process.exitValue() else -1
        return ShellResult(exit, String(bytes, Charsets.UTF_8))
    }

    private companion object {
        const val I_TELEPHONY = "com.android.internal.telephony.ITelephony"
        const val I_SUBSCRIPTION_MANAGER = "com.android.internal.telephony.ISubscriptionManager"
    }
}
