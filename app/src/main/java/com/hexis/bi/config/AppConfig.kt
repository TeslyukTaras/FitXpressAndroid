package com.hexis.bi.config

import com.hexis.bi.BuildConfig

/** Bundled release configuration shared by every build variant. */
object AppConfig {
    /** Controls suit UI, navigation and operations; normal body scans remain available. */
    const val suitVisible: Boolean = false

    val debugToolsVisible: Boolean = BuildConfig.DEBUG && BuildConfig.ENVIRONMENT == "dev"
}
