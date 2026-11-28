package net.marshalwatch.cot

import net.marshalwatch.cot.model.GeoPoint

/**
 * The whitelisted subset of a CoT event (data-contracts §3.2). Everything else in <detail> is
 * skipped by the parser and never allocated.
 */
data class CotEnvelope(
    val uid: String,
    val type: String,
    val timeMs: Long,
    val staleMs: Long,
    val point: GeoPoint?,
    val callsign: String? = null,
    val hasEndpoint: Boolean = false, // contact@endpoint or <takv>: a live device, not a dropped marker
    val team: String? = null,
    val role: String? = null,
    val courseDeg: Double? = null,
    val speedMps: Double? = null,
    val batteryPct: Int? = null,
    val hrBpm: Int? = null,
    val linkUid: String? = null,
    val linkRelation: String? = null,
    val emergencyType: String? = null,
    val emergencyText: String? = null,
    val emergencyCancel: Boolean = false,
    val chatSenderCallsign: String? = null,
    val chatRoom: String? = null,
    val chatId: String? = null,     // __chat@id (room uid, or the sender uid for a DM)
    val chatMessageId: String? = null,
    val chatSenderUid: String? = null, // from link@uid under __chat / chatgrp@uid0
    val chatDestUid: String? = null,   // chatgrp@uid1
    val remarks: String? = null,
)
