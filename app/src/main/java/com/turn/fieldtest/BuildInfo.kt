package com.turn.fieldtest

/** Which build a phone runs, for Settings → About, Diagnostics, session records and raw recordings. */
object BuildInfo {
    /** "0.1.0 (42) · a1b2c3d · built 2026-12-02 18:05Z" */
    val label: String get() = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${BuildConfig.GIT_SHA} · built ${BuildConfig.BUILD_TIME}"

    /** Stored as a session's appVersion: version name plus commit, e.g. "0.1.0+a1b2c3d". */
    val appVersion: String get() = "${BuildConfig.VERSION_NAME}+${BuildConfig.GIT_SHA}"
}
