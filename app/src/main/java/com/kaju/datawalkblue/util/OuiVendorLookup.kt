package com.kaju.datawalkblue.util

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader

object OuiVendorLookup {
    @Volatile
    private var vendorByOui: Map<String, String>? = null

    fun preload(context: Context, assetFileName: String = "oui.csv") {
        if (vendorByOui != null) return
        synchronized(this) {
            if (vendorByOui != null) return
            vendorByOui = loadOuiMapFromAsset(context, assetFileName)
        }
    }

    fun lookupVendorName(context: Context, macAddress: String?, assetFileName: String = "oui.csv"): String? {
        val mac = macAddress ?: return null
        if (vendorByOui == null) {
            preload(context, assetFileName)
        }
        val key = normalizeOuiKeyFromMac(mac) ?: return null
        return vendorByOui?.get(key)
    }

    private fun normalizeOuiKeyFromMac(macAddress: String): String? {
        val cleaned = macAddress
            .trim()
            .replace(":", "")
            .replace("-", "")
            .replace(" ", "")
            .uppercase()

        if (cleaned.length < 6) return null
        return cleaned.substring(0, 6)
    }

    private fun loadOuiMapFromAsset(context: Context, assetFileName: String): Map<String, String> {
        val map = HashMap<String, String>(32_768)
        try {
            context.assets.open(assetFileName).use { input ->
                BufferedReader(InputStreamReader(input, Charsets.UTF_8)).use { reader ->
                    var isFirst = true
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (isFirst) {
                            isFirst = false
                            continue
                        }
                        val fields = parseCsvLine(line)
                        if (fields.size < 3) continue
                        val assignment = fields[1].trim().uppercase()
                        val orgName = fields[2].trim().ifBlank { null } ?: continue
                        if (assignment.length == 6) {
                            map[assignment] = orgName
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // If file missing or unreadable, keep map empty.
        }
        return map
    }

    private fun parseCsvLine(line: String): List<String> {
        val out = ArrayList<String>(4)
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        sb.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                c == ',' && !inQuotes -> {
                    out.add(sb.toString())
                    sb.setLength(0)
                }
                else -> sb.append(c)
            }
            i++
        }
        out.add(sb.toString())
        return out
    }
}
