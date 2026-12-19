package com.loghub.suite.data.catalog

import com.loghub.suite.data.model.SuiteAppId
import com.loghub.suite.data.model.SuiteAppSpec
import com.loghub.suite.data.model.SuiteCategory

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
        accentColorHex = 0xFFF59E0B,
        category = SuiteCategory.SYSTEM_ENERGY,
        isZeroInternet = true
    )

    val wiCellLog = SuiteAppSpec(
        id = SuiteAppId.WICELLLOG,
        displayName = "WiCellLog",
        releasePackageId = "com.wicelllog.analyzer",
        debugPackageId = "com.wicelllog.analyzer.debug",
        githubOwner = "viktors1982",
        githubRepo = "WiCellLog",
        accentColorHex = 0xFFA855F7,
        category = SuiteCategory.CONNECTIVITY,
        isZeroInternet = false
    )

    val vektorLog = SuiteAppSpec(
        id = SuiteAppId.VEKTORLOG,
        displayName = "VektorLog",
        releasePackageId = "com.vektorlog.gps",
        debugPackageId = "com.vektorlog.gps.debug",
        githubOwner = "viktors1982",
        githubRepo = "VektorLog",
        accentColorHex = 0xFF10B981,
        category = SuiteCategory.NAVIGATION,
        isZeroInternet = false
    )

    val flightLog = SuiteAppSpec(
        id = SuiteAppId.FLIGHTLOG,
        displayName = "FlightLog",
        releasePackageId = "com.flightlog.aviation",
        debugPackageId = "com.flightlog.aviation.debug",
        githubOwner = "viktors1982",
        githubRepo = "FlightLog",
        accentColorHex = 0xFF38BDF8,
        category = SuiteCategory.NAVIGATION,
        isZeroInternet = false
    )

    val vitalLog = SuiteAppSpec(
        id = SuiteAppId.VITALLOG,
        displayName = "VitalLog",
        releasePackageId = "com.vitallog.health",
        debugPackageId = "com.vitallog.health.debug",
        githubOwner = "viktors1982",
        githubRepo = "VitalLog",
        accentColorHex = 0xFF14B8A6,
        category = SuiteCategory.HEALTH_NUTRITION,
        isZeroInternet = true
    )

    val macroLog = SuiteAppSpec(
        id = SuiteAppId.MACROLOG,
        displayName = "MacroLog",
        releasePackageId = "com.macrolog.nutrition",
        debugPackageId = "com.macrolog.nutrition.debug",
        githubOwner = "viktors1982",
        githubRepo = "MacroLog",
        accentColorHex = 0xFFFB7185,
        category = SuiteCategory.HEALTH_NUTRITION,
        isZeroInternet = true
    )

    val ledgerLog = SuiteAppSpec(
        id = SuiteAppId.LEDGERLOG,
        displayName = "LedgerLog",
        releasePackageId = "com.ledgerlog.finance",
        debugPackageId = "com.ledgerlog.finance.debug",
        githubOwner = "viktors1982",
        githubRepo = "LedgerLog",
        accentColorHex = 0xFFF43F5E,
        category = SuiteCategory.FINANCE_HOME,
        isZeroInternet = true
    )

    val sonicLog = SuiteAppSpec(
        id = SuiteAppId.SONICLOG,
        displayName = "SonicLog",
        releasePackageId = "com.soniclog.acoustics",
        debugPackageId = "com.soniclog.acoustics.debug",
        githubOwner = "viktors1982",
        githubRepo = "SonicLog",
        accentColorHex = 0xFFEC4899,
        category = SuiteCategory.ACOUSTICS_SCIENCE,
        isZeroInternet = true
    )

    val orbitLog = SuiteAppSpec(
        id = SuiteAppId.ORBITLOG,
        displayName = "OrbitLog",
        releasePackageId = "com.orbitlog.cosmos",
        debugPackageId = "com.orbitlog.cosmos.debug",
        githubOwner = "viktors1982",
        githubRepo = "OrbitLog",
        accentColorHex = 0xFF818CF8,
        category = SuiteCategory.ACOUSTICS_SCIENCE,
        isZeroInternet = false
    )

    val gridLog = SuiteAppSpec(
        id = SuiteAppId.GRIDLOG,
        displayName = "GridLog",
        releasePackageId = "com.gridlog.energy",
        debugPackageId = "com.gridlog.energy.debug",
        githubOwner = "viktors1982",
        githubRepo = "GridLog",
        accentColorHex = 0xFFF97316,
        category = SuiteCategory.SYSTEM_ENERGY,
        isZeroInternet = false
    )

    val latviaLog = SuiteAppSpec(
        id = SuiteAppId.LATVIALOG,
        displayName = "LatviaLog",
        releasePackageId = "com.latvialog.heritage",
        debugPackageId = "com.latvialog.heritage.debug",
        githubOwner = "viktors1982",
        githubRepo = "LatviaLog",
        accentColorHex = 0xFFDC4C5E,
        category = SuiteCategory.CULTURE_HERITAGE,
        isZeroInternet = true
    )

    val logHub = SuiteAppSpec(
        id = SuiteAppId.LOGHUB,
        displayName = "LogHub",
        releasePackageId = "com.loghub.suite",
        debugPackageId = "com.loghub.suite.debug",
        githubOwner = "viktors1982",
        githubRepo = "LogHub",
        accentColorHex = 0xFF00E5FF,
        category = SuiteCategory.SUITE_HUB,
        isZeroInternet = false,
        isSelf = true
    )

    val managedApps: List<SuiteAppSpec> = listOf(
        voltLog,
        wiCellLog,
        vektorLog,
        flightLog,
        vitalLog,
        macroLog,
        ledgerLog,
        sonicLog,
        orbitLog,
        gridLog,
        latviaLog
    )

    val allApps: List<SuiteAppSpec> = managedApps + logHub

    fun findById(id: SuiteAppId): SuiteAppSpec = allApps.first { it.id == id }

    fun findByPackageId(packageId: String?): SuiteAppSpec? {
        if (packageId.isNullOrBlank()) return null
        return allApps.firstOrNull { it.matchesPackage(packageId) }
    }
}
