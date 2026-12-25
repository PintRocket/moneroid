package com.moneroid.core.wallet

import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/**
 * Restore height from a block number or a date, as Monero GUI does.
 * Port of monero-gui 22d82174 js/Utils.js parseDateStringOrRestoreHeightAsInteger and
 * js/Wizard.js getApproximateBlockchainHeight: an offline estimate from fixed reference
 * points, minus a month of margin, so no node is asked.
 */
public object RestoreHeight {
    /** Null if [input] is neither a block number nor a date GUI accepts. Blank = 0. */
    public fun parse(input: String, net: MoneroNetwork, today: LocalDate = LocalDate.now(ZoneOffset.UTC)): Long? {
        val v = input.trim()
        if (v.isEmpty()) return 0
        if (v.length == 10 && v.indexOf('-') == 4) return date(v, net)
        // A date typed without hyphens (20201225), as GUI accepts.
        if (v.length == 8 && v.all(Char::isDigit) && v.take(4).toInt() in 2014..today.year) {
            return date("${v.substring(0, 4)}-${v.substring(4, 6)}-${v.substring(6, 8)}", net)
        }
        return if (v.all(Char::isDigit) && v.length <= 10) v.toLong() else null
    }

    private fun date(iso: String, net: MoneroNetwork): Long? = try {
        // JS new Date("YYYY-MM-DD") is UTC midnight.
        estimate(LocalDate.parse(iso).atStartOfDay(ZoneOffset.UTC).toEpochSecond(), net)
    } catch (_: DateTimeParseException) {
        null
    }

    /** getApproximateBlockchainHeight, same constants and integer steps. */
    public fun estimate(requestedTime: Long, net: MoneroNetwork): Long {
        val birth = when (net) { MoneroNetwork.MAINNET -> 1397818193L; MoneroNetwork.TESTNET -> 1410295020L; MoneroNetwork.STAGENET -> 1518932025L }
        val forkTime = when (net) { MoneroNetwork.MAINNET -> 1458748658L; MoneroNetwork.TESTNET -> 1448285909L; MoneroNetwork.STAGENET -> 1520937818L }
        val forkBlock = when (net) { MoneroNetwork.MAINNET -> 1009827L; MoneroNetwork.TESTNET -> 624634L; MoneroNetwork.STAGENET -> 32000L }
        if (requestedTime < birth) return 0
        var height: Long
        val secondsPerBlock: Long
        if (requestedTime > birth && requestedTime < forkTime) {
            height = Math.floorDiv(requestedTime - birth, 60L)
            secondsPerBlock = 60
        } else {
            height = Math.floorDiv(forkBlock * 120 + (requestedTime - forkTime), 120L)
            secondsPerBlock = 120
        }
        // "testnet got some huge rollbacks, so the estimation is way off"
        val rolledBack = when (net) { MoneroNetwork.TESTNET -> 342100L; MoneroNetwork.STAGENET -> 60000L; MoneroNetwork.MAINNET -> 0L }
        if (height > rolledBack) height -= rolledBack
        val blocksPerMonth = 60L * 60 * 24 * 30 / secondsPerBlock
        return if (height - blocksPerMonth > 0) height - blocksPerMonth else 0
    }
}
