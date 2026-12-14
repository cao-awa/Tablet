package com.github.kusa233.tablet.net

import com.github.kusa233.tablet.persistence.PatientData
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Wire protocol between the simulation server and the game client.
 *
 * Transport: TCP with a 4-byte big-endian length prefix followed by one
 * UTF-8 JSON [Envelope]. Every message is an [Envelope]; the [Envelope.kind]
 * discriminates the payload. The client sends requests, the server answers
 * with either an ack or a state push; snapshots are broadcast on every tick.
 */
@Serializable
data class Envelope(
    val kind: String,
    /** Correlation id for request/ack pairing (0 for server pushes). */
    val id: Long = 0,
    /** Present for messages that carry a single patient. */
    val patient: PatientData? = null,
    /** Present for batch payloads (roster, patients). */
    val patients: List<PatientData> = emptyList(),
    /** Present for admits (archetype) and drug boluses (id). */
    val string: String = "",
    /** Generic numeric argument (mg dose, slot number, ...). */
    val number: Double = 0.0,
) {
    companion object {
        // ---- client -> server requests ----
        const val HELLO = "hello"
        const val ADMIT = "admit"               // string = archetype key, number = count
        const val ADMINISTER = "administer"     // string = drug id, number = mg; patient.id = target
        const val DEFIBRILLATE = "defibrillate" // patient.id = target
        const val REMOVE = "remove"             // patient.id = target (transport out)
        const val SAVE_ALL = "save_all"
        const val PAUSE = "pause"               // number: 1 = paused, 0 = running

        // ---- server -> client ----
        const val WELCOME = "welcome"           // number = server tick
        const val ACK = "ack"                   // mirrors the request id
        const val ROSTER = "roster"             // patients = full roster state
        const val TICK = "tick"                 // number = tick; patients = full roster state
        const val ERROR = "error"               // string = message
    }
}

/** Framing helpers shared by both ends. */
object Protocol {
    /** Max frame size guard (a full roster of patients is well under this). */
    const val MAX_FRAME = 4 * 1024 * 1024

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "kind"
    }

    fun encode(envelope: Envelope): String = json.encodeToString(Envelope.serializer(), envelope)

    fun decode(text: String): Envelope = json.decodeFromString(Envelope.serializer(), text)
}
