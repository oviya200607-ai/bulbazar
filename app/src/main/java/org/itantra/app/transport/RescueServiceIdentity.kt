package org.itantra.app.transport

/** Pure filtering rules for iTantra's pre-association Wi-Fi P2P DNS-SD record. */
internal object RescueServiceIdentity {
    private const val INSTANCE_PREFIX = "iTantraRescue"
    private const val NODE_INSTANCE_PREFIX = "iTantraNode"
    private const val SERVICE_TYPE = "_itantra._tcp"
    private const val ROLE = "rescue-station"
    private const val PROTOCOL = "itantra-v1"

    fun matchesService(instanceName: String, registrationType: String): Boolean =
        (instanceName.startsWith(INSTANCE_PREFIX, ignoreCase = true) ||
            instanceName.startsWith(NODE_INSTANCE_PREFIX, ignoreCase = true) ||
            instanceName.contains("itantra", ignoreCase = true)) &&
            registrationType.contains(SERVICE_TYPE, ignoreCase = true)

    fun matchesTxtRecord(fullDomainName: String, record: Map<String, String>): Boolean =
        fullDomainName.contains(SERVICE_TYPE, ignoreCase = true) &&
            (record["app"] == "itantra" || (record["role"] == ROLE && record["protocol"] == PROTOCOL))
}
