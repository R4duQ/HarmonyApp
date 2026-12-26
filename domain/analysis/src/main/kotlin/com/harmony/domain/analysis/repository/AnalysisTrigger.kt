package com.harmony.domain.analysis.repository

/** Allows data modules (e.g. after downloading an ML model) to trigger background analysis. */
interface AnalysisTrigger {
    fun scheduleNow()
}
