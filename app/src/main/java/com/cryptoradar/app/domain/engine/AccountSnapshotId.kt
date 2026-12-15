package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AccountSnapshot
import java.security.MessageDigest

/** Stable local snapshot identifier bound to one valued account snapshot. */
object AccountSnapshotId {
    fun of(snapshot: AccountSnapshot?): String? {
        if (snapshot == null) return null
        val canonical = buildString {
            append(snapshot.receivedAtMillis).append('|').append(snapshot.pricedEquityUsdt)
            append('|').append(snapshot.unpricedAssetCount).append('|').append(snapshot.balancesComplete)
            snapshot.assets.sortedBy { it.symbol }.forEach { asset ->
                append('|').append(asset.symbol).append(':').append(asset.quantity)
                    .append(':').append(asset.valueUsdt?.toString() ?: "null")
                    .append(':').append(asset.valuationStatus.name)
                    .append(':').append(asset.priceAtMillis?.toString() ?: "null")
            }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { String.format(java.util.Locale.US, "%02x", it) }.take(16)
        return "snap-$hex"
    }
}
