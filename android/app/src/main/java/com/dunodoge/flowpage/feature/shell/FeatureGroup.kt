package com.dunodoge.flowpage.feature.shell

import com.dunodoge.flowpage.BuildConfig

/**
 * The four product capability groups gated for release (§12.6, matrix I18 / L31 / R27 / T30).
 *
 * I = 收笺 (intake), L = 管理 (library), R = 阅读 (reader), T = 转移 (transfer/import-export/share).
 */
enum class FeatureGroup(val token: String, val label: String) {
    INTAKE("INTAKE", "收笺"),
    LIBRARY("LIBRARY", "管理"),
    READER("READER", "阅读"),
    TRANSFER("TRANSFER", "转移"),
    ;

    companion object {
        val ALL: Set<FeatureGroup> = entries.toSet()

        fun fromToken(token: String): FeatureGroup? =
            entries.firstOrNull { it.token.equals(token.trim(), ignoreCase = true) }

        /**
         * Parse a comma-separated token list. Blank/absent -> [ALL]: a build with no override exposes
         * every verified group (debug). Unknown tokens are dropped (and a release gate fails on them).
         */
        fun parse(csv: String?): Set<FeatureGroup> {
            if (csv.isNullOrBlank()) return ALL
            return csv.split(",").mapNotNull { fromToken(it) }.toSet()
        }
    }
}

/**
 * Release capability gate (§12.6). Single source of the groups enabled in THIS build, fed by the
 * `RELEASED_FEATURE_GROUPS` BuildConfig field: debug lists all four; release lists only groups whose
 * acceptance passed. A group that is absent gets its UI entries hidden by nulling its dependencies in
 * [FeatureDependencies] (the existing "dependency null => entry hidden, no placeholder" seam) — never a
 * fake or placeholder entry. **Rollback = drop the group token from the release list only**: this hides
 * that group's entries and never deletes tables, clears the local DB, or removes remote records, so the
 * new schema and user data are preserved.
 */
object ReleaseFeatureGates {

    /** Groups released in the running build (from BuildConfig). */
    val released: Set<FeatureGroup> = FeatureGroup.parse(BuildConfig.RELEASED_FEATURE_GROUPS)

    fun isReleased(group: FeatureGroup): Boolean = group in released

    /** Pure filter used by callers and tests: the visible groups = [all] ∩ [released]. */
    fun visible(all: Set<FeatureGroup>, released: Set<FeatureGroup>): Set<FeatureGroup> = all intersect released
}