package com.loghub.suite.data.catalog

import com.loghub.suite.data.model.SuiteAppId
import com.loghub.suite.data.model.SuiteAppSpec

object SuiteCatalog {

    const val ACTION_CHECK_UPDATES = "com.loghub.suite.ACTION_CHECK_UPDATES"
    const val EXTRA_PACKAGE_ID = "extra_package_id"
    const val EXTRA_AUTO_CHECK = "extra_auto_check"

    val voltLog = SuiteAppSpec(
        id = SuiteAppId.VOLTLOG,
        displayName = "VoltLog",
        releasePackageId = "com.voltlog.battery",
        debugPackageId = "com.voltlog.battery.debug",
        githubOwner = "viktors1982",
        githubRepo = "VoltLog",
        accentColorHex = 0xFFF59E0B
    )

    val wiCellLog = SuiteAppSpec(
        id = SuiteAppId.WICELLLOG,
        displayName = "WiCellLog",
        releasePackageId = "com.wicelllog.analyzer",
        debugPackageId = "com.wicelllog.analyzer.debug",
        githubOwner = "viktors1982",
        githubRepo = "WiCellLog",
        accentColorHex = 0xFFA855F7
    )

    val vektorLog = SuiteAppSpec(
        id = SuiteAppId.VEKTORLOG,
        displayName = "VektorLog",
        releasePackageId = "com.vektorlog.gps",
        debugPackageId = "com.vektorlog.gps.debug",
        githubOwner = "viktors1982",
        githubRepo = "VektorLog",
        accentColorHex = 0xFF10B981
    )

    val flightLog = SuiteAppSpec(
        id = SuiteAppId.FLIGHTLOG,
        displayName = "FlightLog",
        releasePackageId = "com.flightlog.aviation",
        debugPackageId = "com.flightlog.aviation.debug",
        githubOwner = "viktors1982",
        githubRepo = "FlightLog",
        accentColorHex = 0xFF38BDF8
    )

    val vitalLog = SuiteAppSpec(
        id = SuiteAppId.VITALLOG,
        displayName = "VitalLog",
        releasePackageId = "com.vitallog.health",
        debugPackageId = "com.vitallog.health.debug",
        githubOwner = "viktors1982",
        githubRepo = "VitalLog",
        accentColorHex = 0xFF14B8A6
    )

    val logHub = SuiteAppSpec(
        id = SuiteAppId.LOGHUB,
        displayName = "LogHub",
        releasePackageId = "com.loghub.suite",
        debugPackageId = "com.loghub.suite.debug",
        githubOwner = "viktors1982",
        githubRepo = "LogHub",
        accentColorHex = 0xFF00E5FF,
        isSelf = true
    )

    val managedApps: List<SuiteAppSpec> = listOf(voltLog, wiCellLog, vektorLog, flightLog, vitalLog)
    val allApps: List<SuiteAppSpec> = listOf(voltLog, wiCellLog, vektorLog, flightLog, vitalLog, logHub)

    fun findById(id: SuiteAppId): SuiteAppSpec = allApps.first { it.id == id }

    fun findByPackageId(packageId: String?): SuiteAppSpec? {
        if (packageId.isNullOrBlank()) return null
        return allApps.firstOrNull { it.matchesPackage(packageId) }
    }
}
