package net.marshalwatch.cot.model

/**
 * The 7 quick-comms lines, fixed order = frequency of use (phase2/radial-quick-actions §4).
 * [instant] skips the 3 s undo window (CEASE FIRE only: a delayed safety stop is worse than a false one).
 * [raisesAlert] is the AlertKind a receiving launcher shows on S10, if any.
 */
enum class CannedMessage(val wire: String, val instant: Boolean = false, val raisesAlert: AlertKind? = null) {
    CEASE_FIRE("CEASE FIRE", instant = true, raisesAlert = AlertKind.CEASE_FIRE),
    NEED_MEDIC("NEED MEDIC", raisesAlert = AlertKind.NEED_MEDIC),
    ON_POSITION("ON POSITION"),
    MOVING("MOVING"),
    NEED_BACKUP("NEED BACKUP", raisesAlert = AlertKind.NEED_BACKUP),
    ALL_CLEAR("ALL CLEAR"),
    RTB("RTB"),
    ;

    companion object {
        fun fromWire(text: String): CannedMessage? {
            val t = text.trim()
            return entries.firstOrNull { it.wire.equals(t, ignoreCase = true) }
        }
    }
}
