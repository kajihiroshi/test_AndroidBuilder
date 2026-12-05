package com.example.contactxls

import android.annotation.SuppressLint
import android.content.ContentProviderOperation
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telephony.SubscriptionManager

/**
 * Reading and writing the two address books this app treats separately:
 *  - the phone address book, via ContactsContract (the normal Android contacts provider), and
 *  - the SIM card(s), via the long-standing content://icc/adn provider.
 *
 * SIM (ICC/ADN) access is not a documented public API; it is present on most real devices
 * but may be missing or locked down on emulators. Every SIM call is defensive and reports a
 * reason rather than crashing.
 */
object Contacts {

    data class Entry(val name: String, val number: String)

    private val ICC: Uri = Uri.parse("content://icc/adn")

    // ---------------------------------------------------------------- phone

    fun readPhone(ctx: Context): List<Entry> {
        val out = ArrayList<Entry>()
        val proj = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj, null, null,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " COLLATE NOCASE ASC",
        )?.use { c ->
            val iName = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val iNum = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (c.moveToNext()) {
                val name = if (iName >= 0) c.getString(iName) ?: "" else ""
                val num = if (iNum >= 0) c.getString(iNum) ?: "" else ""
                if (name.isNotBlank() || num.isNotBlank()) out.add(Entry(name, num))
            }
        }
        return out
    }

    /** Inserts each entry as a new raw contact. Returns how many were added. */
    fun writePhone(ctx: Context, entries: List<Entry>): Int {
        var added = 0
        for (e in entries) {
            if (e.name.isBlank() && e.number.isBlank()) continue
            val ops = ArrayList<ContentProviderOperation>()
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                    .build()
            )
            if (e.name.isNotBlank()) {
                ops.add(
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(
                            ContactsContract.Data.MIMETYPE,
                            ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,
                        )
                        .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, e.name)
                        .build()
                )
            }
            if (e.number.isNotBlank()) {
                ops.add(
                    ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(
                            ContactsContract.Data.MIMETYPE,
                            ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                        )
                        .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, e.number)
                        .withValue(
                            ContactsContract.CommonDataKinds.Phone.TYPE,
                            ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE,
                        )
                        .build()
                )
            }
            try {
                ctx.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
                added++
            } catch (_: Exception) {
                // Skip the one that failed; keep importing the rest.
            }
        }
        return added
    }

    // ---------------------------------------------------------------- SIM

    /** The ADN content URIs to try: one per active subscription, else the bare provider. */
    @SuppressLint("MissingPermission")
    private fun iccUris(ctx: Context): List<Uri> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
            try {
                val sm = ctx.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
                val subs = sm?.activeSubscriptionInfoList
                if (!subs.isNullOrEmpty()) {
                    return subs.map { Uri.parse("content://icc/adn/subId/${it.subscriptionId}") }
                }
            } catch (_: Exception) {
            }
        }
        return listOf(ICC)
    }

    class SimResult(val entries: List<Entry>, val error: String?)

    fun readSim(ctx: Context): SimResult {
        val out = ArrayList<Entry>()
        var lastError: String? = null
        var anyCursor = false
        for (uri in iccUris(ctx)) {
            try {
                ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    anyCursor = true
                    val iName = c.getColumnIndex("name")
                    val iNum = c.getColumnIndex("number")
                    while (c.moveToNext()) {
                        val name = if (iName >= 0) c.getString(iName) ?: "" else ""
                        val num = if (iNum >= 0) c.getString(iNum) ?: "" else ""
                        if (name.isNotBlank() || num.isNotBlank()) out.add(Entry(name, num))
                    }
                }
            } catch (ex: Exception) {
                lastError = ex.message ?: ex.toString()
            }
        }
        val err = if (!anyCursor && out.isEmpty())
            (lastError ?: "SIM contacts are not available on this device/emulator.")
        else null
        return SimResult(out, err)
    }

    class WriteResult(val added: Int, val error: String?)

    /** Appends entries to the first available SIM. Returns count added and the first error, if any. */
    fun writeSim(ctx: Context, entries: List<Entry>): WriteResult {
        val uri = iccUris(ctx).firstOrNull() ?: ICC
        var added = 0
        var firstError: String? = null
        for (e in entries) {
            if (e.name.isBlank() && e.number.isBlank()) continue
            try {
                val values = ContentValues().apply {
                    put("tag", e.name)
                    put("number", e.number.filter { it.isDigit() || it == '+' || it == '*' || it == '#' })
                }
                val result = ctx.contentResolver.insert(uri, values)
                if (result != null) added++ else if (firstError == null) firstError =
                    "The SIM rejected the write (full, or ICC writes are blocked here)."
            } catch (ex: Exception) {
                if (firstError == null) firstError = ex.message ?: ex.toString()
            }
        }
        return WriteResult(added, firstError)
    }
}
