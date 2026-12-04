package com.example.siminfo

/**
 * Reads the IMEI with root on Android 10+, where normal apps are blocked.
 *
 * `service call iphonesubinfo <code>` calls the phone-info service directly. The
 * transaction code for "get IMEI" differs between Android versions, so we scan a
 * range of codes and keep a 15-digit result that passes the IMEI Luhn checksum.
 * That checksum is what separates a real IMEI from a 15-digit IMSI, which another
 * transaction (getSubscriberId) would return.
 */
object RootImei {
    suspend fun read(slotCount: Int): Map<Int, String> {
        val result = HashMap<Int, String>()
        for (slot in 0 until slotCount) {
            // One su call per slot: a shell loop over codes, with markers to split the output.
            val script = "for c in \$(seq 1 22); do echo \"@@@ \$c\"; " +
                "service call iphonesubinfo \$c i32 $slot 2>/dev/null; done"
            val out = Root.runAsRoot(script)
            findImei(out)?.let { result[slot] = it }
        }
        return result
    }

    private val codeMarker = Regex("""@@@ (\d+)""")

    /** Splits the output into per-code sections and returns the first valid IMEI. */
    private fun findImei(output: String): String? {
        val sections = codeMarker.split(output)
        for (section in sections) {
            val candidate = digitsFromParcel(section)
            if (candidate.length == 15 && luhnValid(candidate)) return candidate
        }
        return null
    }

    // The service_call output shows each parcel line with an ASCII rendering in single quotes,
    // e.g. '....3.5.0.0...' for UTF-16 text. The IMEI digits are those ASCII digits in order.
    private val quoted = Regex("""'([^']*)'""")

    private fun digitsFromParcel(section: String): String {
        val sb = StringBuilder()
        for (m in quoted.findAll(section)) {
            for (ch in m.groupValues[1]) if (ch in '0'..'9') sb.append(ch)
        }
        return sb.toString()
    }

    /** Luhn checksum: every IMEI satisfies it. */
    private fun luhnValid(number: String): Boolean {
        if (number.length < 2 || number.any { it !in '0'..'9' }) return false
        var sum = 0
        val parity = number.length % 2
        for (i in number.indices) {
            var d = number[i] - '0'
            if (i % 2 == parity) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
        }
        return sum % 10 == 0
    }
}
