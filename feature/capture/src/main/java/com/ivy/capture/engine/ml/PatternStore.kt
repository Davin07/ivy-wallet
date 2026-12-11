package com.ivy.capture.engine.ml

/** Persistence port for learned patterns. Android wiring uses a file in the app's private dir. */
interface PatternStore {
    suspend fun read(): String?
    suspend fun write(json: String)
}
