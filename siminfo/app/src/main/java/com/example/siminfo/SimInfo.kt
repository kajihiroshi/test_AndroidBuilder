package com.example.siminfo

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

/** IMEI of one radio slot (a dual-SIM phone has two). */
data class ImeiEntry(val slot: Int, val imei: String?, val source: String)

/** One SIM / subscription. */
data class SimEntry(
    val slot: Int,
    val present: Boolean,
    val state: String,       // READY, ABSENT, PIN required...
    val carrier: String,
    val displayName: String,
    val number: String,      // often empty: not all carriers store it on the SIM
    val subId: Int,
    val mccMnc: String,
    val country: String,
    val roaming: Boolean,
)

data class PhoneInfo(
    val hasTelephony: Boolean,
    val slotCount: Int,
    val imeis: List<ImeiEntry>,
    val sims: List<SimEntry>,
    val note: String,
)

object SimInfo {
    /** Reads IMEIs and SIM details. [READ_PHONE_STATE] must already be granted. */
    @SuppressLint("MissingPermission", "HardwareIds")
    suspend fun read(context: Context): PhoneInfo {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return PhoneInfo(false, 0, emptyList(), emptyList(), "No telephony service on this device.")
        if (tm.phoneType == TelephonyManager.PHONE_TYPE_NONE &&
            context.packageManager.hasSystemFeature("android.hardware.telephony").not()
        ) {
            return PhoneInfo(false, 0, emptyList(), emptyList(),
                "This device has no phone radio (common on tablets and emulators), so there is no IMEI or SIM.")
        }

        val slotCount = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) tm.activeModemCount else tm.phoneCount
        }.getOrDefault(1).coerceAtLeast(1)

        val imeis = ArrayList<ImeiEntry>()
        var restricted = false
        for (slot in 0 until slotCount) {
            val (value, source) = readImei(tm, slot)
            if (source == "restricted") restricted = true
            imeis += ImeiEntry(slot, value, source)
        }

        // Android 10+ blocks IMEI for normal apps: fall back to root if any slot is missing.
        if (imeis.any { it.imei == null } && Root.available()) {
            val rooted = RootImei.read(slotCount)
            for (i in imeis.indices) {
                if (imeis[i].imei == null) rooted[imeis[i].slot]?.let { imeis[i] = ImeiEntry(imeis[i].slot, it, "root") }
            }
        }

        val sims = readSims(context, tm, slotCount)
        val note = when {
            imeis.all { it.imei != null } -> ""
            restricted && !Root.available() ->
                "Android 10+ allows the IMEI to be read only by system apps. Enable root (this app will then " +
                    "read it with `su`), or run on an older Android where the permission is enough."
            restricted -> "IMEI read with root because Android 10+ blocks it for normal apps."
            else -> "IMEI not available on this device."
        }
        return PhoneInfo(true, slotCount, imeis, sims, note)
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    private fun readImei(tm: TelephonyManager, slot: Int): Pair<String?, String> = try {
        val value = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> tm.getImei(slot)
            else -> @Suppress("DEPRECATION") tm.getDeviceId(slot)
        }
        if (value.isNullOrBlank()) null to "unavailable" else value to "api"
    } catch (e: SecurityException) {
        null to "restricted"  // Android 10+ for a normal app
    } catch (e: Exception) {
        null to "unavailable"
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    private fun readSims(context: Context, tm: TelephonyManager, slotCount: Int): List<SimEntry> {
        val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
        val active = runCatching { sm?.activeSubscriptionInfoList }.getOrNull().orEmpty()
        val bySlot = active.associateBy { it.simSlotIndex }

        return (0 until slotCount).map { slot ->
            val state = simState(tm, slot)
            val sub = bySlot[slot]
            if (sub == null) {
                SimEntry(slot, present = state == "READY" || state == "LOADED", state = state,
                    carrier = "", displayName = "", number = "", subId = -1, mccMnc = "", country = "", roaming = false)
            } else {
                val mcc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) sub.mccString ?: "" else @Suppress("DEPRECATION") sub.mcc.toString()
                val mnc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) sub.mncString ?: "" else @Suppress("DEPRECATION") sub.mnc.toString()
                SimEntry(
                    slot = slot,
                    present = true,
                    state = state,
                    carrier = sub.carrierName?.toString() ?: "",
                    displayName = sub.displayName?.toString() ?: "",
                    number = phoneNumber(context, tm, sub.subscriptionId).ifBlank { sub.number ?: "" },
                    subId = sub.subscriptionId,
                    mccMnc = listOf(mcc, mnc).filter { it.isNotBlank() }.joinToString("/"),
                    country = sub.countryIso?.uppercase() ?: "",
                    roaming = sub.dataRoaming == SubscriptionManager.DATA_ROAMING_ENABLE,
                )
            }
        }
    }

    private fun simState(tm: TelephonyManager, slot: Int): String {
        val state = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) tm.getSimState(slot) else tm.simState
        }.getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN)
        return when (state) {
            TelephonyManager.SIM_STATE_ABSENT -> "ABSENT"
            TelephonyManager.SIM_STATE_READY -> "READY"
            TelephonyManager.SIM_STATE_PIN_REQUIRED -> "PIN required"
            TelephonyManager.SIM_STATE_PUK_REQUIRED -> "PUK required"
            TelephonyManager.SIM_STATE_NETWORK_LOCKED -> "Network locked"
            TelephonyManager.SIM_STATE_NOT_READY -> "Not ready"
            TelephonyManager.SIM_STATE_PERM_DISABLED -> "Disabled"
            TelephonyManager.SIM_STATE_CARD_IO_ERROR -> "Card error"
            TelephonyManager.SIM_STATE_CARD_RESTRICTED -> "Restricted"
            else -> "UNKNOWN"
        }
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    private fun phoneNumber(context: Context, tm: TelephonyManager, subId: Int): String = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
            sm?.getPhoneNumber(subId) ?: ""
        } else {
            @Suppress("DEPRECATION") tm.createForSubscriptionId(subId).line1Number ?: ""
        }
    }.getOrDefault("")
}
