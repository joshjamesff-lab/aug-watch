package net.marshalwatch.cot

/** CoT types the watch cares about (data-contracts §3.1). Everything else is rejected after the root tag. */
object Interest {
    private val exact = setOf("b-a-g", "b-t-f", "b-m-p-w", "b-m-p-s-m", "b-m-p-c", "t-x-d-d")

    /** 2525 marker types WearTAK's plugin marker API emits (our waypoints use these, see WaypointKind). */
    val MARKER_TYPES = setOf("a-u-G", "a-h-G", "a-n-G")

    fun matches(type: String): Boolean =
        type.startsWith("a-f-") || type.startsWith("b-a-o-") || type in exact || type in MARKER_TYPES
}
